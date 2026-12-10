#!/usr/bin/env python3
"""Structural WFF checks for every generated face module.

Complements the official wff-validator (XSD): parses each
res/raw/watchface.xml, verifies the manifest contract
(hasCode=false, format version 4, no service), watch_face_info.xml
preview, and that every referenced hand drawable and the preview
exist on disk. Exit 1 with one line per problem.
"""
import os, re, sys
import xml.etree.ElementTree as ET

ROOT = os.path.dirname(os.path.abspath(__file__))
NS = "{http://schemas.android.com/apk/res/android}"
COLOR_RE = re.compile(r"#([0-9A-Fa-f]{6}|[0-9A-Fa-f]{8})")
R_STRING_RE = re.compile(r"[a-z][a-z0-9_]*")
DRAWABLE_EXTS = (".png", ".webp", ".xml", ".jpg")


def _parse_xml(path, label, problems):
    if not os.path.exists(path):
        problems.append(f"{label}: missing file")
        return None
    try:
        return ET.parse(path).getroot()
    except ET.ParseError as exc:
        problems.append(f"{label}: invalid XML ({exc})")
        return None


def _has_drawable(mod, res_name, exts=DRAWABLE_EXTS):
    for sub in ("src/main/res/drawable", "src/main/res/drawable-nodpi"):
        base = os.path.join(mod, sub, res_name)
        if any(os.path.exists(base + ext) for ext in exts):
            return True
    return False


problems = []
modules = sorted(
    d for d in os.listdir(ROOT)
    if not d.startswith(".")
    and os.path.isdir(os.path.join(ROOT, d))
    and d not in ("build", "apks", "fonts", "__pycache__")
)
for slug in modules:
    mod = os.path.join(ROOT, slug)
    wf = os.path.join(mod, "src/main/res/raw/watchface.xml")
    root = _parse_xml(wf, f"{slug}: res/raw/watchface.xml", problems)
    if root is None:
        continue
    if root.tag != "WatchFace" or root.get("width") != "450" or root.get("height") != "450":
        problems.append(f"{slug}: WatchFace root must be 450x450")
    scene = root.find("Scene")
    if scene is None:
        problems.append(f"{slug}: missing Scene")
    manifest = _parse_xml(
        os.path.join(mod, "src/main/AndroidManifest.xml"),
        f"{slug}: AndroidManifest.xml",
        problems,
    )
    if manifest is not None:
        app = manifest.find("application")
        if app is None or app.get(NS + "hasCode") != "false":
            problems.append(f"{slug}: application must set hasCode=false")
        if manifest.find(".//service") is not None:
            problems.append(f"{slug}: WFF face must declare no service")
        props = {p.get(NS + "name"): p.get(NS + "value") for p in app.findall("property")} if app is not None else {}
        if props.get("com.google.wear.watchface.format.version") != "4":
            problems.append(f"{slug}: format version property must be 4")
    info = _parse_xml(
        os.path.join(mod, "src/main/res/xml/watch_face_info.xml"),
        f"{slug}: res/xml/watch_face_info.xml",
        problems,
    )
    if info is not None:
        preview = info.find("Preview")
        if preview is None or preview.get("value") != "@drawable/preview":
            problems.append(f"{slug}: watch_face_info.xml Preview must be @drawable/preview")
    strings_path = os.path.join(mod, "src/main/res/values/strings.xml")
    strings_map = {}
    strings_root = _parse_xml(strings_path, f"{slug}: res/values/strings.xml", problems)
    if strings_root is not None:
        for s_el in strings_root.findall("string"):
            strings_map[s_el.get("name", "")] = "".join(s_el.itertext())
        if not strings_map.get("watch_face_name", "").strip():
            problems.append(f"{slug}: strings.xml missing non-empty watch_face_name")
    uc = root.find("UserConfigurations")
    valid_configs = 0
    cfg_ids = set()
    color_channels = {}
    if uc is not None:
        for cfg in uc:
            if cfg.tag in ("ColorConfiguration", "ListConfiguration", "BooleanConfiguration"):
                cid = cfg.get("id", "")
                if not cid:
                    problems.append(f"{slug}: {cfg.tag} missing id")
                elif cid in cfg_ids:
                    problems.append(f"{slug}: duplicate UserConfiguration id '{cid}'")
                cfg_ids.add(cid)
                cdn = cfg.get("displayName", "")
                if not R_STRING_RE.fullmatch(cdn) or not strings_map.get(cdn, "").strip():
                    problems.append(f"{slug}: {cfg.tag} '{cid}' displayName='{cdn}' must be a bare R.string name in strings.xml")
                dv = cfg.get("defaultValue")
                if cfg.tag in ("ColorConfiguration", "ListConfiguration"):
                    opt_tag = "ColorOption" if cfg.tag == "ColorConfiguration" else "ListOption"
                    opts = cfg.findall(opt_tag)
                    if len(opts) <= 1:
                        problems.append(f"{slug}: {cfg.tag} '{cid}' has <=1 option (dropped by dwf-runtime)")
                    else:
                        valid_configs += 1
                    seen_ids, seen_names = set(), set()
                    chan_counts = set()
                    for opt in opts:
                        oid = opt.get("id", "")
                        odn = opt.get("displayName", "")
                        if oid in seen_ids:
                            problems.append(f"{slug}: {cfg.tag} '{cid}' duplicate option id '{oid}'")
                        seen_ids.add(oid)
                        if not R_STRING_RE.fullmatch(odn) or not strings_map.get(odn, "").strip():
                            problems.append(f"{slug}: {cfg.tag} '{cid}' option '{oid}' displayName='{odn}' must be a bare R.string name in strings.xml")
                        else:
                            resolved = strings_map[odn].strip()
                            if resolved in seen_names:
                                problems.append(f"{slug}: {cfg.tag} '{cid}' duplicate resolved option name '{resolved}'")
                            seen_names.add(resolved)
                        if cfg.tag == "ColorConfiguration":
                            cols = (opt.get("colors") or "").split()
                            if not cols:
                                problems.append(f"{slug}: ColorConfiguration '{cid}' option '{oid}' has empty colors")
                            else:
                                chan_counts.add(len(cols))
                                for col in cols:
                                    if not COLOR_RE.fullmatch(col):
                                        problems.append(f"{slug}: ColorConfiguration '{cid}' option '{oid}' invalid color '{col}'")
                    if cfg.tag == "ColorConfiguration":
                        if len(chan_counts) > 1:
                            problems.append(f"{slug}: ColorConfiguration '{cid}' inconsistent color channel counts {sorted(chan_counts)}")
                        if chan_counts:
                            color_channels[cid] = min(chan_counts)
                    if dv not in seen_ids:
                        problems.append(f"{slug}: {cfg.tag} '{cid}' defaultValue='{dv}' not in option ids")
                else:
                    if dv not in ("TRUE", "FALSE"):
                        problems.append(f"{slug}: BooleanConfiguration '{cid}' invalid defaultValue='{dv}'")
                    else:
                        valid_configs += 1
            elif cfg.tag == "PhotosConfiguration":
                cid = cfg.get("id", "")
                if cid:
                    cfg_ids.add(cid)
                valid_configs += 1
    cust_slots = [s for s in root.findall(".//Scene//ComplicationSlot") if s.get("isCustomizable", "TRUE").upper() != "FALSE"]
    if info is not None:
        ed_el = info.find("Editable")
        is_editable = ed_el is not None and ed_el.get("value", "false").lower() == "true"
        has_editor_pages = valid_configs > 0 or len(cust_slots) > 0
        if is_editable != has_editor_pages:
            problems.append(f"{slug}: watch_face_info.xml Editable={is_editable} mismatches editor pages (configs={valid_configs}, slots={len(cust_slots)})")
    # Validate ComplicationSlots, Scene config refs, and all referenced resources
    seen_slot_ids = set()
    for slot in root.findall(".//Scene//ComplicationSlot"):
        sid = slot.get("slotId", "")
        if not sid:
            problems.append(f"{slug}: ComplicationSlot missing slotId")
        elif sid in seen_slot_ids:
            problems.append(f"{slug}: duplicate ComplicationSlot slotId '{sid}'")
        seen_slot_ids.add(sid)
        sup = (slot.get("supportedTypes") or "").split()
        comp_types = [c.get("type") for c in slot.findall("Complication")]
        if len(comp_types) != len(set(comp_types)):
            problems.append(f"{slug}: ComplicationSlot '{sid}' has duplicate Complication type")
        missing_types = sorted(set(sup) - set(comp_types))
        if missing_types:
            problems.append(f"{slug}: ComplicationSlot '{sid}' missing Complication layout for {missing_types}")
        dp = slot.find("DefaultProviderPolicy")
        if dp is not None:
            dpt = dp.get("defaultSystemProviderType")
            if dpt and dpt != "EMPTY" and sup and dpt not in sup:
                problems.append(f"{slug}: ComplicationSlot '{sid}' defaultSystemProviderType='{dpt}' not in supportedTypes")
    if scene is not None:
        for el in scene.iter():
            if el.tag in ("ListConfiguration", "BooleanConfiguration"):
                cid = el.get("id", "")
                if cid not in cfg_ids:
                    problems.append(f"{slug}: Scene {el.tag} '{cid}' not declared in UserConfigurations")
            for attr_val in el.attrib.values():
                for m in re.finditer(r"\[CONFIGURATION\.([\w]+)(?:\.(\d+))?\]", attr_val):
                    cid, idx_s = m.group(1), m.group(2)
                    if cid not in cfg_ids:
                        problems.append(f"{slug}: undeclared configuration reference {m.group(0)}")
                    elif idx_s is not None and cid in color_channels and int(idx_s) >= color_channels[cid]:
                        problems.append(f"{slug}: out-of-range color channel {m.group(0)} (max {color_channels[cid] - 1})")
            if el.text:
                for m in re.finditer(r"\[CONFIGURATION\.([\w]+)(?:\.(\d+))?\]", el.text):
                    cid, idx_s = m.group(1), m.group(2)
                    if cid not in cfg_ids:
                        problems.append(f"{slug}: undeclared configuration reference {m.group(0)}")
                    elif idx_s is not None and cid in color_channels and int(idx_s) >= color_channels[cid]:
                        problems.append(f"{slug}: out-of-range color channel {m.group(0)} (max {color_channels[cid] - 1})")
    drawables = os.path.join(mod, "src/main/res/drawable")
    # Bitmap, not vector: the face-selection UI casts the preview
    # Icon to BitmapDrawable and crashes on vector drawables.
    if not os.path.exists(os.path.join(drawables, "preview.png")):
        problems.append(f"{slug}: missing drawable/preview.png")
    checked_hands = set()
    checked_drawables = set()
    for el in root.iter():
        res = el.get("resource")
        if not res or res.startswith("["):
            continue
        if el.tag in ("HourHand", "MinuteHand", "SecondHand"):
            if res not in checked_hands:
                checked_hands.add(res)
                # Hands are PNG bitmaps: the Push memory validator does
                # not measure vector drawables as hand assets.
                if not _has_drawable(mod, res, exts=(".png",)):
                    problems.append(f"{slug}: missing hand bitmap drawable/{res}.png")
        elif el.tag in ("Image", "Character"):
            if res not in checked_drawables:
                checked_drawables.add(res)
                if not _has_drawable(mod, res):
                    problems.append(f"{slug}: missing drawable resource '{res}' (referenced by <{el.tag}>)")
if len(modules) != 34:
    problems.append(f"expected 34 face modules, found {len(modules)}")
if problems:
    print("\n".join(problems)); sys.exit(1)
print(f"OK: {len(modules)} WFF face modules pass structural checks")
