#!/usr/bin/env python3
"""Structural WFF checks for every generated face module.

Complements the official wff-validator (XSD): parses each
res/raw/watchface.xml, verifies the manifest contract
(hasCode=false, format version 4, no service), watch_face_info.xml
preview, and that every referenced hand drawable and the preview
exist on disk. Exit 1 with one line per problem.
"""
import os, sys
import xml.etree.ElementTree as ET

ROOT = os.path.dirname(os.path.abspath(__file__))
NS = "{http://schemas.android.com/apk/res/android}"
problems = []
modules = sorted(d for d in os.listdir(ROOT)
                 if os.path.isdir(os.path.join(ROOT, d)) and d not in ("build", "apks", "fonts"))
for slug in modules:
    mod = os.path.join(ROOT, slug)
    wf = os.path.join(mod, "src/main/res/raw/watchface.xml")
    if not os.path.exists(wf):
        problems.append(f"{slug}: missing res/raw/watchface.xml"); continue
    root = ET.parse(wf).getroot()
    if root.tag != "WatchFace" or root.get("width") != "450" or root.get("height") != "450":
        problems.append(f"{slug}: WatchFace root must be 450x450")
    if root.find("Scene") is None:
        problems.append(f"{slug}: missing Scene")
    manifest = ET.parse(os.path.join(mod, "src/main/AndroidManifest.xml")).getroot()
    app = manifest.find("application")
    if app is None or app.get(NS + "hasCode") != "false":
        problems.append(f"{slug}: application must set hasCode=false")
    if manifest.find(".//service") is not None:
        problems.append(f"{slug}: WFF face must declare no service")
    props = {p.get(NS + "name"): p.get(NS + "value") for p in app.findall("property")} if app is not None else {}
    if props.get("com.google.wear.watchface.format.version") != "4":
        problems.append(f"{slug}: format version property must be 4")
    info = ET.parse(os.path.join(mod, "src/main/res/xml/watch_face_info.xml")).getroot()
    preview = info.find("Preview")
    if preview is None or preview.get("value") != "@drawable/preview":
        problems.append(f"{slug}: watch_face_info.xml Preview must be @drawable/preview")
    uc = root.find("UserConfigurations")
    valid_configs = 0
    if uc is not None:
        for cfg in uc:
            if cfg.tag in ("ColorConfiguration", "ListConfiguration"):
                if len(cfg) <= 1:
                    problems.append(f"{slug}: {cfg.tag} '{cfg.get('id')}' has <=1 option (dropped by dwf-runtime)")
                else:
                    valid_configs += 1
            elif cfg.tag in ("BooleanConfiguration", "PhotosConfiguration"):
                valid_configs += 1
    cust_slots = [s for s in root.findall(".//Scene//ComplicationSlot") if s.get("isCustomizable", "TRUE").upper() != "FALSE"]
    ed_el = info.find("Editable")
    is_editable = ed_el is not None and ed_el.get("value", "false").lower() == "true"
    has_editor_pages = valid_configs > 0 or len(cust_slots) > 0
    if is_editable != has_editor_pages:
        problems.append(f"{slug}: watch_face_info.xml Editable={is_editable} mismatches editor pages (configs={valid_configs}, slots={len(cust_slots)})")
    drawables = os.path.join(mod, "src/main/res/drawable")
    # Bitmap, not vector: the face-selection UI casts the preview
    # Icon to BitmapDrawable and crashes on vector drawables.
    if not os.path.exists(os.path.join(drawables, "preview.png")):
        problems.append(f"{slug}: missing drawable/preview.png")
    text = open(wf).read()
    for hand in ('resource="hour_hand"', 'resource="minute_hand"', 'resource="second_hand"'):
        if hand in text:
            # Hands are PNG bitmaps: the Push memory validator does
            # not measure vector drawables as hand assets.
            name = hand.split('"')[1] + ".png"
            if not os.path.exists(os.path.join(drawables, name)):
                problems.append(f"{slug}: missing drawable/{name}")
if len(modules) != 34:
    problems.append(f"expected 34 face modules, found {len(modules)}")
if problems:
    print("\n".join(problems)); sys.exit(1)
print(f"OK: {len(modules)} WFF face modules pass structural checks")
