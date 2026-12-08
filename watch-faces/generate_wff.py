#!/usr/bin/env python3
"""Generate resource-only WFF face modules from the WatchFaceSpec catalogue.
Contract (developer.android.com/training/wearables/wff/setup+build, samples
SimpleDigital/SimpleAnalog, fetched 2026-12-06): one face per APK,
resource-only android:hasCode="false", no service; property
com.google.wear.watchface.format.version=4 (WFF4=Wear OS 6/API36);
res/raw/watchface.xml <WatchFace width="450" height="450">;
res/xml/watch_face_info.xml <Preview value="@drawable/preview"/>;
application label is the face name. Faces are delivered by Watch Face
Push from the Watch app (:watch:wear, applicationId
com.vayunmathur.watch), so each package is
com.vayunmathur.watch.watchfacepush.<name> as the Push API requires.
Generated modules mirror the repo's common-conventions-app
signing/build types/versioning (see README) without applying that
convention. Regenerate: python3 watch-faces/generate_wff.py [slug...]
"""
import base64, math, os, re, shutil, struct, sys, zlib
ROOT = os.path.dirname(os.path.abspath(__file__))
# Preview bitmaps are rendered by interpreting the face's own
# res/raw/watchface.xml (see xml_preview.py), never hand-drawn per face.
sys.path.insert(0, ROOT)
from xml_preview import render_preview_from_xml  # noqa: E402
SRC_PREVIEWS = os.path.join(ROOT, "..", "watch-wear", "src", "main", "res", "drawable")
K1_BG_ANNULUS = {}
_CUR_BULB = None
N2_FACES = {"analog_arcs", "concentric", "modular", "reveal"}
ELEMENT_BLACK_BG = {
    "adventure", "analog_arcs", "analog_bold", "chronograph", "concentric",
    "corsa", "create", "curry", "expedition", "field", "modular", "pacific",
    "reveal", "weave",
}

FACES = [
    ("analog", "Watch Analog", False, "#FF8AB4F8"), ("pilot", "Watch Pilot", False, "#FF8AB4F8"),
    ("concentric", "Watch Concentric", False, "#FF8AB4F8"), ("digital_bold", "Watch Digital Bold", True, "#FF8AB4F8"),
    ("modular", "Watch Modular", True, "#FF8AB4F8"), ("analog_arcs", "Watch Analog Arcs", False, "#FFF9AB78"),
    ("analog_bold", "Watch Analog Bold", False, "#FFFFFFFF"), ("pilot_bold", "Watch Pilot Bold", False, "#FFFFD54F"),
    ("adventure", "Watch Adventure", False, "#FF81C995"), ("field", "Watch Field", False, "#FFA8C7FA"),
    ("expedition", "Watch Expedition", False, "#FFF28B82"), ("pacific", "Watch Pacific", False, "#FF78D9EC"),
    ("chronograph", "Watch Chronograph", False, "#FFE8EAED"), ("vista", "Watch Vista", False, "#FFF6AEA9"),
    ("large_scale", "Watch Large Scale", False, "#FFFFFFFF"), ("bold_utility", "Watch Bold Utility", True, "#FFAECBFA"),
    ("reveal", "Watch Reveal", True, "#FFD7AEFB"), ("prime", "Watch Prime", True, "#FFFDE293"),
    ("corsa", "Watch Corsa", True, "#FFF28B82"), ("rotation", "Watch Rotation", True, "#FFA8DAB5"),
    ("create", "Watch Create", True, "#FFF9AB78"), ("active", "Watch Active", False, "#FF7EE787"),
    ("bedtime", "Watch Bedtime Mode", False, "#FF8E9AAF"), ("downtime", "Watch Downtime", False, "#FFBDC1C6"),
    ("school", "Watch School", False, "#FFFDE293"), ("track", "Watch Track", False, "#FFF28B82"),
    ("time_in_time", "Watch TimeInTime", False, "#FFAECBFA"), ("abstract", "Watch Abstract", False, "#FFD7AEFB"),
    ("arts_culture", "Watch Arts & Culture", False, "#FFF6AEA9"), ("colorform", "Watch Colorform", False, "#FFF28B82"),
    ("shapes", "Watch Shapes", False, "#FFA8DAB5"), ("ink", "Watch Ink", False, "#FF78D9EC"),
    ("weave", "Watch Weave", False, "#FFF9AB78"), ("curry", "Watch Stephen Curry", False, "#FFFF9800"),
]

# Group B exact sources (2026-12-07 deobf loop; jadx=/tmp/deobf/out/sources,
# rwf.apk resources via aapt2 dump xmltree, Koru=/tmp/wff2/assets):
# - digital_bold (Jan BoldDigital, grid 192, x2.34375): bounds izu.java:14
#   RectF(18.5,18.5,173.5,173.5); JUST_TIME size 86 izr.java:22 -> 202.
# - adventure (Jan, grid 192): time ixd.java:14 RectF(49,45,143,87) q36
#   fmm.java:244; day/date/DIGITAL/AMPM ixd.java:17-20 + iwy.java:46-97
#   q8->19; digital bulbs (42,108,44x44) res/pL.xml (aapt2) -> (98,253,103).
# - vista (Jan Artist): colon iyr.java:16 RectF(85.5,32.92,88.5,60.38),
#   digit h 27.44, spacing 6 iyo.java:44 (l()); digit PNGs 36x56/19x56/
#   colon 6x58 in rwf.apk (aapt2 res/mF,cg,GO.png) -> centre (204,110).
# - large_scale (Jan Accessible): Circular time iwi.java:14
#   RectF(0,36.67,192,96) size64 eeo.java:299 -> (0,86,450,139,150);
#   bulb (59.03,99,73.94) res/Ig.xml -> (138,232,173).
# - modular (Koru 480, x0.9375): Clock y104 h152 font144, bulbs
#   (39,263,120),(180,329,120),(320,263,120) modular/main.css default.
# - expedition (Koru 456, x0.98684): digital Clock y31.4%+4 h59 font58,
#   local-time centres 141/228/315.6 y227 expedition/main.css:464-471;
#   bulbs centres 38%/62%,65% size88 -> (128,249,87),(236,249,87).
# - chronograph (Koru 480, x0.9375): HourHand svg 20x140 tip130,
#   MinuteHand 16x180 tip172, subdial hand 12x66 y6, hole r4,
#   centre text font28 chronograph/main.css:85,110-117,352.
# - bold_utility (Koru 456, x0.98684): stacked (91.88,34,194x384)
#   font150, sec (300,181.74,92) font56, bulb centres (167,348),
#   (290,348) size88, date (48,202,232x50) font60 boldutility20/main.css.
# Per-face layout specs copied from the stock Create Watch Face (rwf)
# previews/definitions: dial style, hand colours/shapes and digital
# text layout. Fonts and artwork are our own (DejaVu/system + PIL
# geometry); no stock assets ship. Colours are #AARRGGBB.
# digital: list of (format, x, y, w, h, size, colour) DigitalClocks.
# slots: (x, y, size) circular complication areas drawn on the dial;
# preview renders sample values in them, the device shows the slot.
SPEC = {
 "analog":       dict(mode="analog", dial="analog", center_hollow=True, hh="#FFA2C2F7", mh="#FFFFFFFF", sh="#FF2E5FB0", hw=34, mw=8, sw=3, hour_len=135, min_len=198, sec_len=203, center=12, slots=[(175,281,101,"hr")], ambient_dim=True, dial_accent="#FFA2C2F7", center_tint=2, flavor_opts=[("blue","Blue","#FFA2C2F7 #FFA2C2F7 #FF2E5FB0"),("sage","Sage","#FFCCE4DF #FFCCE4DF #FF9ECEC4"),("pink","Pink","#FFFABBFF #FFFABBFF #FFE040FB"),("amber","Amber","#FFFFD54F #FFFFD54F #FFF9AB78")]),
 "pilot":        dict(mode="analog", dial="pilot", hh="#FFCCE4DF", mh="#FFFFFFFF", sh="#FF9ECEC4", hw=33, mw=13, sw=3, hour_len=138, min_len=208, sec_len=203, center=11, center_hollow=True, outline_h=True, outline_wt=3, ambient_dim=True, dial_accent="#FFCCE4DF", center_tint=0, flavor_opts=[("sage","Sage","#FFCCE4DF #FFCCE4DF #FF9ECEC4"),("blue","Blue","#FFA2C2F7 #FFA2C2F7 #FF2E5FB0"),("pink","Pink","#FFFABBFF #FFFABBFF #FFE040FB"),("amber","Amber","#FFFFD54F #FFFFD54F #FFF9AB78")]),
 "concentric":   dict(mode="digital", dial="concentric", digital=[("hh",106,135,210,180,110,"#FFE8E2D9"),("mm",268,192,124,64,36,"#FFE8E2D9")]),
 "digital_bold": dict(mode="digital", dial="plain", flavor_default="bubblegum", digital=[("quad",115,86,226,284,202,["[CONFIGURATION.themeColor.0]","[CONFIGURATION.themeColor.1]","[CONFIGURATION.themeColor.2]","[CONFIGURATION.themeColor.3]"])], flavor_opts=[("bubblegum","Pomelo","#FFFFCBC9 #FFF99586 #FFFDB78F #FFFFCAED"),("a28","A28","#FFFFEECE #FFFFB94F #FFFDB78F #FFFFD786"),("a10","A10","#FFF1FFB7 #FFB0B692 #FFD0D9AA #FFD8EC81"),("a16","A16","#FFB5D093 #FFD3FF9B #FFADF7B9 #FF699D87"),("a33","A33","#FF99F3FF #FFA2C2F7 #FFAEB4FF #FF9DFFE8"),("a22","A22","#FFC2F8FF #FFFFD3AB #FFFFE7AB #FFFFB999")]),
 "modular":      dict(mode="digital", dial="modular", digital=[("hh:mm",0,103,450,143,131,"#FFFFFFFF","MEDIUM")], slots=[(64,245,94,"generic"),(178,300,94,"generic"),(293,245,94,"generic")]),  # default_arcs: Clock y110 h152 font140, bulbs (68,261,100),(190,320,100),(313,261,100) @480 x0.9375 (modular/main.css default_arcs)
 "analog_arcs":  dict(mode="analog", dial="arcs", bulb_style="arc", hh="#FFB0E8EC", mh="#FFFFFFFF", sh="#FF26C6DA", hw=28, mw=12, sw=3, hour_len=112, min_len=185, sec_len=175, center=12, outline_h=True, slots=[(183,98,84,"icon_hr"),(276,183,84,"date_slot"),(93,178,94,"hr"),(178,271,94,"steps")], ambient_dim=True),
 "analog_bold":  dict(mode="analog", dial="analogbold", hand_shadow=True, analog_rect=(0, 0, 450, 450), hh="#FFFABBFF", mh="#FFFFFFFF", sh="#FFDD56E9", hw=36, mw=7, sw=2, hour_len=140, min_len=198, sec_len=206, center=12, center_color="#FFFABBFF", ambient_dim=True, dial_accent="#FFA279A5", center_tint=2, flavor_opts=[("pink","Pink","#FFA279A5 #FFFABBFF #FFDD56E9"),("blue","Blue","#FF7C9CD6 #FFA2C2F7 #FF2E5FB0"),("sage","Sage","#FF8FAE9F #FFCCE4DF #FF9ECEC4"),("amber","Amber","#FFC79A3B #FFFFD54F #FFF9AB78")]),
 "pilot_bold":   dict(mode="analog", dial="pilotbold", hand_shadow=True, analog_rect=(0, 0, 450, 450), hh="#FFCCE4DF", mh="#FFFFFFFF", sh="#FF9ECEC4", hw=36, mw=12, sw=3, hour_len=135, min_len=204, sec_len=206, center=12, ambient_dim=True, dial_accent="#FFCCE4DF", center_tint=0, flavor_opts=[("sage","Sage","#FFCCE4DF #FFCCE4DF #FF9ECEC4"),("blue","Blue","#FFA2C2F7 #FFA2C2F7 #FF2E5FB0"),("pink","Pink","#FFFABBFF #FFFABBFF #FFDD56E9"),("amber","Amber","#FFFFD54F #FFFFD54F #FFF9AB78")]),
 "adventure":    dict(mode="digital", dial="adventure", flavor=True, digital=[("hh:mm",115,105,220,98,84,"[CONFIGURATION.themeColor.0]")], slots=[(98,253,103,"comp_hr"),(248,253,103,"comp_steps")]),
 "field":        dict(mode="analog", dial="field", hh="#FFFFBDF8", mh="#FFFFBDF8", sh="#FFFF79FA", hw=24, mw=24, sw=3, hour_len=133, min_len=192, sec_len=195, center=42, center_color="#FFFFBDF8", center_dot="#FFFF79FA", center_dot_d=19, outline_h=True, outline_m=True, outline_wt=6, ambient_dim=True),
 "expedition":   dict(mode="digital", dial="expedition", bulb_style="arc", hh="#FFC5FE4B", digital=[("hh:mm",45,145,360,58,57,"#FFD3D7D3","MEDIUM")], slots=[(128,249,87,"generic"),(236,249,87,"steps")]),
 "pacific":      dict(mode="analog", dial="pacific", hh="#FFA2C2F7", mh="#FFFFFFFF", sh="#FF2E5FB0", hw=38, mw=12, sw=5, hour_len=136, min_len=204, sec_len=206, center=12, ambient_dim=True, dial_accent="#FFA2C2F7", center_tint=2, slots=[(28,183,84,"generic"),(338,183,84,"generic")], flavor_opts=[("blue","Blue","#FFA2C2F7 #FFA2C2F7 #FF2E5FB0"),("sage","Sage","#FFCCE4DF #FFCCE4DF #FF9ECEC4"),("pink","Pink","#FFFABBFF #FFFABBFF #FFDD56E9"),("amber","Amber","#FFFFD54F #FFFFD54F #FFF9AB78")]),
 "chronograph":  dict(mode="hybrid", dial="chrono", hh="#FF9AA0A6", mh="#FF202124", sh="#FF202124", hw=19, mw=11, hour_len=122, min_len=176, sec_len=205, center=14, no_second=True, ambient_dim=True, digital=[("hh:mm",115,122,220,44,30,"#FF485246")], slots=[]),
 "vista":        dict(mode="digital", dial="vista", digital=[("h:mm",104,73,200,72,64,"#FFFFFFFF","LIGHT")]),
 "large_scale":  dict(mode="digital", dial="largescale", digital=[("h:mm",0,86,450,139,150,"#FFC7FF81")], slots=[(138,232,173,"ring_hr")]),
 "bold_utility": dict(mode="digital", dial="boldutility", sec_color="#FFD9F99D", sec_size=55, digital=[("hh",92,34,194,192,150,"#FFB8C5FF"),("mm",92,226,194,192,150,"#FFB8C5FF")], slots=[(296,179,91,"sec"),(121,300,87,"generic"),(243,300,87,"generic")]),
 "reveal":       dict(mode="digital", dial="reveal", digital=[("hh:mm",25,172,400,95,75,"#FFFFFFFF")], slots=[(101,30,94,"generic","EMPTY"),(259,30,94,"generic","EMPTY"),(11,178,94,"generic","EMPTY"),(345,178,94,"generic","EMPTY"),(101,326,94,"generic","EMPTY"),(259,326,94,"generic","EMPTY")]),
 # Prime stock: WordClockWatchFaceService/jtn case2 (192 grid x2.34375);
 # hour colour = colourway color-b, default Pomelo #F8908B (jac.java:142),
 # flavours A06/A16/A33/A24 color-b below (jac.java:142,162,178,194).
 "prime":        dict(mode="digital", dial="plain", prime=True, flavor_default="pomelo", flavor_opts=[("pomelo","Pomelo","#FFF8908B"),("spearmint","Spearmint","#FF9DF8AB"),("aqua","Aqua","#FF99F3FF"),("peach","Peach","#FFFFB891")]),
 # Corsa stock = RushHour Koru (480 scaler x0.9375): digital 76,160,132x68
 # @40 color-a (rushhour/main.css:75,84-85, theme fallback #9da8b2);
 # minute hand path tip160 w24 color-b #b6d7fc (main.css:387-388,354);
 # hours-ring 155,308,130 @48 (main.css:329,339); bulbs 204,72,108 and
 # 296,224,108 arc-width4 (main.css:203-204,207).
 "corsa":        dict(mode="hybrid", dial="corsa", outline_wt=7, hh="#FFB6D7FC", mh="#FFB6D7FC", sh="#FFB6D7FC", hw=14, mw=23, hour_len=59, min_len=150, min_tail=32, sec_len=205, center=23, center_color="#FFB6D7FC", no_second=True, hide_hour=True, outline_m=True, digital=[("hh:mm",71,150,124,64,38,"#FFDAE1F9")], bulb=("#FF0E1116",["#FFB6D7FC"],4), slots=[(178,72,101,"icon_hr"),(275,216,101,"generic")]),
 # Rotation stock: RotationWatchFaceService/jrp case3 (192x2.34375);
 # hands jsd19 hour 75x19 q-10, jsd2 minute 93x11 q-6, jrz4 second
 # tip87+4 stroke2 (x2.34375: tips 152/204/204, widths 45/26/5);
 # colours Skyrise A02 f/i/l #D4DDFF/#323AFF/#FD7272 (jry/jrp case6);
 # slots APK res/kk.xml left/top/right/bottom (36,74,80,118) etc.
 "rotation":     dict(mode="analog", dial="rotation", hh="#FFD4DDFF", mh="#FF323AFF", sh="#FFFD7272", hw=45, mw=26, sw=5, hour_len=152, min_len=204, sec_len=183, hour_tail=23, min_tail=14, sec_tail=9, center=0, ambient_dim=True, slots=[(84,173,103,"generic"),(173,84,103,"generic"),(263,173,103,"generic"),(173,263,103,"generic")]),
 # Create stock = BananaFonts Koru (480x0.9375): stacked digit images
 # 159x200 centres (150,131),(299,131),(150,319),(299,319) ->
 # quad bbox 76,37,298x375 (bananafonts digital_clock.defs:9-18).
 "create":       dict(mode="digital", dial="plain", layout=True, digital=[("quad",120,92,210,280,192,["#FFA8E063","#FFF6C177","#FFF2994A","#FFD96BD9"])], slots=[]),
 "active":       dict(mode="digital", dial="active", digital=[("hh:mm",37,178,221,94,68,"#FFC1A6FF")], bulb=("#FF322B42",["#FFFF7E9C"],11), slots=[(94,73,90,"generic","EMPTY"),(206,47,113,"generic","EMPTY"),(281,159,131,"generic","EMPTY"),(94,287,90,"generic","EMPTY"),(206,291,113,"generic","EMPTY")]),
 # Mode faces Koru: bedtime clock @120 at width<=450 (bedtimemode/
 # main.css:24-27), arc text @32 r33%; downtime/school @140 on 480 ->
 # 131 (main.css:7), mode arc @28 r140->131 (main.css:4). Only the
 # theme.css fallback colour the clock actually uses ships as a flavour.
 "bedtime":      dict(mode="digital", dial="bedtime", flavor_default="vermillion", flavor_opts=[("vermillion","Vermillion","#FFFA3D5F")], digital=[("hh:mm",15,140,420,170,120,"[CONFIGURATION.themeColor.0]","EXTRA_BOLD")]),
 "downtime":     dict(mode="digital", dial="downtime", flavor_default="jade", flavor_opts=[("jade","Jade","#FFC0CB7E")], digital=[("hh:mm",15,140,420,170,131,"[CONFIGURATION.themeColor.0]","MEDIUM")]),
 "school":       dict(mode="digital", dial="school", flavor_default="marigold", flavor_opts=[("marigold","Marigold","#FFFFD786")], digital=[("hh:mm",15,140,420,170,131,"[CONFIGURATION.themeColor.0]","BLACK")]),
 "track":        dict(mode="digital", dial="track", bulb="#FF242428", layout=True, digital=[("hh",164,178,128,97,106,"#FFDEFFCE"),("mm",159,277,132,97,106,"#FF7FF0FF")], slots=[(183,53,84,"comp_steps")]),  # Track2: jtc.java:9-13 stacked RectFs font54, grid228; perimeter tracker is track_arc_slot() (jtl aA/W/U)
 "time_in_time": dict(mode="analog", dial="timeintime", bulb=("#FF1E181C",["#FFEF8FBD"],7), hh="#FFFFCAED", mh="#FFFFFFFF", sh="#FFEF8FBD", hw=21, mw=6, sw=2, hour_len=83, min_len=121, sec_len=125, center=6, ambient_dim=True, analog_rect=(12,89,272,272), slots=[(258,47,101,"weather"),(310,174,101,"date_slot"),(258,302,101,"hr")]),  # TimeInTime subdial jsu.java:109-137, 192 grid
 "abstract":     dict(mode="analog", dial="plain", bulb="#FF242428", hh="#FF949494", mh="#FFFFFFFF", sh="#FFB0B0B0", hw=30, mw=15, sw=24, hour_len=128, min_len=178, sec_len=207, center=0, sec_style="dot", hour_gap=0, hour_tail=29, min_gap=152, ambient_dim=True, slots=[(175,281,101,"generic")]),  # Abstract fmm case14, 192 grid; hour tip r143/tail r25/glyph widths from orig ink
 "arts_culture": dict(mode="digital", dial="arts", arts_digits=True, digital=[]),
 "colorform":    dict(mode="digital", dial="colorform", layout=True, digital=[("quad",76,38,298,375,188,["#FFF2994A","#FFA8E063","#FF7ED3E8","#FFB39DDB"])], slots=[(169,311,113,"generic")]),  # BananaFonts stacked digits 159x200 on 480 canvas (bananafonts/symbols/digital_clock.defs), 480->450
 "shapes":       dict(mode="analog", dial="shapes", bulb="#FF1C0806", hh="#FFEA4335", mh="#FFFFFFFF", sh="#FFFAD2CF", hw=32, mw=8, sw=2, hour_len=135, min_len=199, sec_len=205, center=9, ambient_dim=True, slots=[(173,281,101,"generic")]),  # Shapes jrp.java case7 + jar/jsh: hour rect 65x13.5 tip57.5, minute line 87 stroke3.5, second line 88 stroke1; default colourway jsg.java a (#EA4335/#FFFFFF/#FAD2CF), 192 grid; bottom bulb jse.java case14
 "ink":          dict(mode="analog", dial="ink", bulb="#FF1A1A1E", hh="#FFFFFFFF", mh="#FFFFFFFF", sh="#FFE8EAED", hw=32, mw=10, sw=2, hour_len=134, min_len=198, sec_len=203, center=16, center_hollow=True, outline_h=True, ambient_dim=True, slots=[(175,68,101,"generic"),(175,281,101,"generic"),(68,175,101,"generic"),(281,175,101,"generic")]),  # TidalPool (=Ink) jrp.java case10: same hand builders as Shapes (jar.j/jar.a/jar.e), 192 grid; 4 bulb slots jsu.java cases 0-2 + jse.java case20 (left/top/right/bottom)
 "weave":        dict(mode="digital", dial="weave", bulb="#FF1C2B1C", layout=True, hh="#FFFFFFFF", mh="#FFFFFFFF", sh="#FFC6FF00", hw=19, mw=19, sw=6, hour_len=127, min_len=174, sec_len=206, center=23, center_color="#FFC6FF00", center_dot="#FF000000", center_dot_d=8, digital=[("hh",163,75,124,150,188,"#FFC6FF00"),("mm",163,225,124,150,188,"#FFC6FF00")], slots=[(23,169,113,"generic"),(315,169,113,"generic"),(169,300,113,"generic")]),  # Tubes (=Weave) DEFAULT analog (tubes/main.css analog): Hour/SweepMinute fill color-a, SweepSecond + centre circle color-d, inner black r4; hands 20x150/20x200/6x220 centre r12, single bulb (180,320,120)->(169,300,113); side bulbs+vertical clock are digital_vertical only, 480->450
 "curry":        dict(mode="hybrid", dial="curry", hh="#FFFFFFFF", mh="#FFFFFFFF", sh="#FFF0795A", hw=15, mw=8, sw=8, hour_len=134, min_len=170, sec_len=170, hour_tail=8, min_tail=8, sec_tail=8, center=19, digital=[("hh:mm:ss",100,128,250,30,26,"#FFF0795A")], slots=[]),  # SCAnalog (=Curry): hour svg 16x143 y-9, minute/second 8x181 y-9, pinion r10, digital font28 (scanalog/main.css), 480->450; fallback colours scanalog/theme.css (#C2C6D2/#F0795A)
}
def C(color):  # #AARRGGBB -> (R, G, B, A)
    return tuple(int(color[i:i + 2], 16) for i in (3, 5, 7, 1))
def _et_norm(frag):
    import xml.etree.ElementTree as _ET
    root = _ET.fromstring(f"<r>{frag}</r>")
    return "".join(_ET.tostring(ch, encoding="unicode") for ch in root)
def dclock(fmt, x, y, w, h, size, color, weight="BOLD", ambient=False, width=None, align="CENTER", ambient_alpha=190):
    var = f'<Variant mode="AMBIENT" target="alpha" value="{ambient_alpha}"/>' if ambient else ""
    wat = f' width="{width}"' if width else ""
    return (f'<DigitalClock x="0" y="0" width="450" height="450"><TimeText format="{fmt}" hourFormat="SYNC_TO_DEVICE" align="{align}" x="{x}" y="{y}" width="{w}" height="{h}">'
            f'{var}<Font family="facefont" size="{size}" weight="{weight}"{wat} color="{color}"/></TimeText></DigitalClock>')
def datetext(x, y, w, size=28, color="#FFE8EAED"):
    return (f'<PartText x="{x}" y="{y}" width="{w}" height="{size + 14}"><Text align="CENTER"><Font family="facefont" size="{size}" weight="BOLD" color="{color}">'
            f'<Template><![CDATA[%s %s]]><Parameter expression="[DAY_OF_WEEK_S]"/><Parameter expression="[DAY_Z]"/></Template></Font></Text></PartText>')
def analogclock(spec):
    hh, mh, sh = spec["hh"], spec["mh"], spec["sh"]; hw = spec.get("hw", 22)
    mw, sw = spec.get("mw", 16), spec.get("sw", 6)
    hl, ml, sl = spec.get("hour_len", 165), spec.get("min_len", 195), spec.get("sec_len", 205)
    rx, ry, rw, rh = spec.get("analog_rect", (0, 0, 450, 450))
    cx, cy = rx + rw // 2, ry + rh // 2
    ht, mt, st = spec.get("hour_tail", 15), spec.get("min_tail", 20), spec.get("sec_tail", 35)
    flav = bool(spec.get("flavor_opts"))
    sec_tint = "[CONFIGURATION.themeColor.2]" if flav else sh
    hour_tint = ' tintColor="[CONFIGURATION.themeColor.1]"' if flav else ""
    amb = '<Variant mode="AMBIENT" target="alpha" value="160"/>' if spec.get("ambient_dim") else ""
    if spec.get("sec_style") == "dot":
        _r = sw // 2
        sec = "" if spec.get("no_second") else (f'<SecondHand resource="second_hand" x="{cx - sw // 2}" y="{cy - sl - _r}" width="{sw}" height="{sl + st}" pivotX="0.5" pivotY="{(sl + _r) / (sl + st):.5f}" tintColor="{sec_tint}"><Variant mode="AMBIENT" target="alpha" value="0"/></SecondHand>')
    else:
        sec = "" if spec.get("no_second") else (f'<SecondHand resource="second_hand" x="{cx - sw // 2}" y="{cy - sl}" width="{sw}" height="{sl + st}" pivotX="0.5" pivotY="{sl / (sl + st):.5f}" tintColor="{sec_tint}"><Variant mode="AMBIENT" target="alpha" value="0"/></SecondHand>')
    centre = ""
    cd = spec.get("center", 16)
    if cd:
        centre_col = f'[CONFIGURATION.themeColor.{spec.get("center_tint", 1)}]' if flav else spec.get("center_color", sh)
        centre = (f'<PartDraw x="{cx - cd // 2}" y="{cy - cd // 2}" width="{cd}" height="{cd}">'
                  f'<Ellipse x="0" y="0" width="{cd}" height="{cd}"><Fill color="{centre_col}"/></Ellipse>')
        if spec.get("dial") == "rotation":
            inner = cd * 45 // 100; off = (cd - inner) // 2
            centre += f'<Ellipse x="{off}" y="{off}" width="{inner}" height="{inner}"><Fill color="#FF000000"/></Ellipse>'
        if spec.get("center_hollow"):
            inner = cd * 55 // 100; off = (cd - inner) // 2
            centre += f'<Ellipse x="{off}" y="{off}" width="{inner}" height="{inner}"><Fill color="#FF000000"/></Ellipse>'
        if spec.get("center_dot"):
            _dd = spec.get("center_dot_d", cd * 45 // 100); _do = (cd - _dd) // 2
            centre += f'<Ellipse x="{_do}" y="{_do}" width="{_dd}" height="{_dd}"><Fill color="{spec["center_dot"]}"/></Ellipse>'
        centre += '</PartDraw>'
    _hour = '' if spec.get('hide_hour') else (f'<HourHand resource="hour_hand" x="{cx - hw // 2}" y="{cy - hl}" width="{hw}" height="{hl + ht}" pivotX="0.5" pivotY="{hl / (hl + ht):.5f}"{hour_tint}>{amb}</HourHand>')
    return (f'<AnalogClock x="0" y="0" width="450" height="450">{_hour}'
            f'<MinuteHand resource="minute_hand" x="{cx - mw // 2}" y="{cy - ml}" width="{mw}" height="{ml + mt}" pivotX="0.5" pivotY="{ml / (ml + mt):.5f}">{amb}</MinuteHand>'
            f'{sec}</AnalogClock>'
            + centre)
def _parttext(x, y, w, h, size, color, template, params, align="CENTER", ambient=220, angle=None, weight="BOLD", bf=False, family="facefont", cdata=True):
    if not params:
        inner = f'<![CDATA[{template}]]>' if cdata else template
    else:
        ps = "".join(f'<Parameter expression="{p}"/>' for p in params)
        inner = (f'<Template><![CDATA[{template}]]>{ps}</Template>' if cdata else f'<Template>{template}{ps}</Template>')
    ang = f' angle="{angle}"' if angle is not None else ''
    _font_el = (f'<BitmapFont family="traced" size="{size}" color="{color}">{inner}</BitmapFont>' if bf
                else f'<Font family="{family}" size="{size}" weight="{weight}" color="{color}">{inner}</Font>')
    return (f'<PartText x="{x}" y="{y}" width="{w}" height="{h}"{ang}><Variant mode="AMBIENT" target="alpha" value="{ambient}"/><Text align="{align}">'
            f'{_font_el}</Text></PartText>')

ALL_SLOT_TYPES = "SHORT_TEXT LONG_TEXT MONOCHROMATIC_IMAGE SMALL_IMAGE PHOTO_IMAGE RANGED_VALUE GOAL_PROGRESS WEIGHTED_ELEMENTS"
def comp_types(w, h, color="#FFFFFFFF", text_size=26, short_inner=None, framed=False, bulb=None, style="stock", ring_color=None, arc_start=0, arc_sweep=360, bare_mono=False, no_disc=False, disc_color=None, disc_outline=None, icon_tint=None):
    # 1-to-1 translation of the stock ComplicationBulb widget
    # (rwf widgets/complication.css, 92px reference bulb):
    # - background DISC (r50%, opacity .2) only for SHORT_TEXT,
    #   MONOCHROMATIC_IMAGE, SMALL_IMAGE; never for LONG_TEXT,
    #   RANGED_VALUE, PHOTO_IMAGE or EMPTY.
    # - background ARC (arc-width 6, inset 3, round cap) for the
    #   other data types; progress arc only for RANGED/GOAL.
    # - EMPTY / no-data: nothing renders at all.
    # - SHORT_TEXT: title (20px) over a centred value (32px),
    #   provider icon 24% at the bottom (y 93% anchor); MONO/SMALL
    #   images 56% centred; PHOTO fills the bulb (inscribed square
    #   here so corners stay inside the round bulb).
    # bulb=(disc colour, ring colours, ring thickness) per-face
    # theme overrides; style="arc" = Expedition arc-background bulb.
    d = min(w, h); ox, oy = (w - d)//2, (h - d)//2
    _ltint = f' tintColor="{icon_tint}"' if icon_tint else ""
    if w >= h * 1.8:  # ComplicationLinear: icon left, then text
        if _CUR_SLUG[0] == "school":
            _is, _ts = 20, 22
            short = (f'<PartImage x="69" y="{(h - _is)//2}" width="{_is}" height="{_is}"{_ltint}><Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]"/></PartImage>'
                     + _parttext(95, 0, 62, h, _ts, color, "%s", ["[COMPLICATION.TEXT]"], align="START"))
        else:
            _is = max(18, h - 16)
            _ts = max(16, min(26, h - 14))
            short = (f'<PartImage x="10" y="{(h - _is)//2}" width="{_is}" height="{_is}"{_ltint}><Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]"/></PartImage>'
                     + _parttext(16 + _is, 0, w - 24 - _is, h, _ts, color, "%s", ["[COMPLICATION.TEXT]"], align="START"))
        long_ = _parttext(8, 0, w - 16, h, max(14, _ts - 6), color, "%s", ["[COMPLICATION.TEXT]"])
        mono = f'<PartImage x="{(w - _is)//2}" y="{(h - _is)//2}" width="{_is}" height="{_is}"{_ltint}><Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]"/></PartImage>'
        small = mono.replace("MONOCHROMATIC_IMAGE", "SMALL_IMAGE")
        photo = f'<PartImage x="0" y="0" width="{w}" height="{h}"><Image resource="[COMPLICATION.PHOTO_IMAGE]"/></PartImage>'
        ranged = _parttext(0, 0, w, h, _ts, color, "%s", ["[COMPLICATION.TEXT]"])
        return (f'<Complication type="SHORT_TEXT">{short}</Complication><Complication type="LONG_TEXT">{long_}</Complication>'
                f'<Complication type="MONOCHROMATIC_IMAGE">{mono}</Complication><Complication type="SMALL_IMAGE">{small}</Complication>'
                f'<Complication type="PHOTO_IMAGE">{photo}</Complication><Complication type="RANGED_VALUE">{ranged}</Complication>'
                f'<Complication type="GOAL_PROGRESS">{ranged}</Complication>')
    if isinstance(bulb, str): bulb = (bulb, ["#FFFFFFFF"], 6)
    _disc_col = bulb[0] if bulb else "#FF2B2733"
    _ring_col = ring_color or (bulb[1][0] if bulb and isinstance(bulb[1], (list, tuple)) else bulb[1] if bulb else "#FFFFFFFF")
    _ring_th = bulb[2] if bulb else max(3, round(d * 6 / 92))
    disc = (f'<PartDraw x="0" y="0" width="{w}" height="{h}">'
            f'<Ellipse x="0" y="0" width="{w}" height="{h}"><Fill color="{disc_color or _disc_col}"/></Ellipse></PartDraw>'
            + (f'<PartDraw x="0" y="0" width="{w}" height="{h}"><Ellipse x="1" y="1" width="{w-2}" height="{h-2}"><Stroke color="{disc_outline}" thickness="2"/></Ellipse></PartDraw>' if disc_outline else ""))
    _in = 3
    _omit0 = _CUR_SLUG[0] in ("ink", "pacific") and arc_start == 0
    _start_pfx = "" if _omit0 else f"{arc_start} + "
    track = (f'<PartDraw x="{ox + _in}" y="{oy + _in}" width="{d - 2*_in}" height="{d - 2*_in}">'
             f'<Arc centerX="{(d - 2*_in)/2}" centerY="{(d - 2*_in)/2}" width="{d - 2*_in - _ring_th}" height="{d - 2*_in - _ring_th}" startAngle="0" endAngle="360"><Stroke color="{'#33' + _ring_col[3:] if len(_ring_col) == 9 else '#33FFFFFF'}" thickness="{_ring_th}" cap="ROUND"/></Arc></PartDraw>')
    progress = (f'<PartDraw x="{ox + _in}" y="{oy + _in}" width="{d - 2*_in}" height="{d - 2*_in}">'
                f'<Arc centerX="{(d - 2*_in)/2}" centerY="{(d - 2*_in)/2}" width="{d - 2*_in - _ring_th}" height="{d - 2*_in - _ring_th}" startAngle="{arc_start}" endAngle="{arc_start + arc_sweep}">'
                f'<Transform target="endAngle" value="{_start_pfx}([COMPLICATION.RANGED_VALUE_VALUE] - [COMPLICATION.RANGED_VALUE_MIN]) * {arc_sweep} / clamp([COMPLICATION.RANGED_VALUE_MAX] - [COMPLICATION.RANGED_VALUE_MIN], 1, 1000000)"/>'
                f'<Stroke color="{_ring_col}" thickness="{_ring_th}" cap="ROUND"/></Arc></PartDraw>')
    bg = track if style == "arc" else "" if style == "ring" else disc
    _frac = "([COMPLICATION.RANGED_VALUE_VALUE] - [COMPLICATION.RANGED_VALUE_MIN]) / clamp([COMPLICATION.RANGED_VALUE_MAX] - [COMPLICATION.RANGED_VALUE_MIN], 1, 1000000)"
    _ro = max(4, round(d * 10 / 92)); _ri = max(3, round(d * 7 / 92))
    _ind = (f'<Group name="ind" x="0" y="0" width="{w}" height="{h}" pivotX="0.5" pivotY="0.5"><Transform target="angle" value="{_start_pfx}{_frac} * {arc_sweep}"/>'
            f'<PartDraw x="{ox + d//2 - _ro}" y="{oy + _in}" width="{2*_ro}" height="{2*_ro}"><Ellipse x="0" y="0" width="{2*_ro}" height="{2*_ro}"><Fill color="#FF000000"/></Ellipse>'
            f'<Ellipse x="{_ro - _ri}" y="{_ro - _ri}" width="{2*_ri}" height="{2*_ri}"><Fill color="{_ring_col}"/></Ellipse></PartDraw></Group>')
    ts = max(18, min(46, round(d * 32 / 92)))
    _p35_short = _CUR_SLUG[0] in ("colorform", "ink", "pacific")
    if style == "arc" and short_inner is None and not bulb:
        short = (track
                 + _parttext(0, oy + int(d * 0.24), w, int(d * 0.24), max(13, round(d * 20 / 92)), color, "%s", ["[COMPLICATION.TITLE]"])
                 + _parttext(0, oy + int(d * 0.36), w, int(d * 0.40), ts, color, "%s", ["[COMPLICATION.TEXT]"])
                 + f'<PartImage x="{ox + (d - max(16, round(d * 0.24)))//2}" y="{oy + int(d * 0.90) - max(16, round(d * 0.24))//2}" width="{max(16, round(d * 0.24))}" height="{max(16, round(d * 0.24))}"><Variant mode="AMBIENT" target="alpha" value="170"/><Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]"/></PartImage>')
    elif short_inner is not None:
        short = bg + short_inner
    elif bulb:
        _isz = max(16, round(d * (0.24 if _p35_short else 0.27)))
        _vy = oy + int(d * (0.36 if _p35_short else 0.31))
        _vh = int(d * (0.40 if _p35_short else 0.34))
        _iy = (oy + int(d * 0.90) - _isz // 2) if _p35_short else (oy + int(d * 0.73))
        short = disc + track + progress + ((_ind) if arc_start else "") + (
            _parttext(0, oy + int(d * 0.24), w, int(d * 0.24), max(13, round(d * 20 / 92)), color, "%s", ["[COMPLICATION.TITLE]"])
            + _parttext(0, _vy, w, _vh, ts, color, "%s", ["[COMPLICATION.TEXT]"])
            + f'<PartImage x="{ox + (d - _isz)//2}" y="{_iy}" width="{_isz}" height="{_isz}"><Variant mode="AMBIENT" target="alpha" value="170"/><Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]"/></PartImage>')
    else:
        _is = max(16, round(d * (0.24 if _p35_short else 0.27)))
        _vy = oy + int(d * (0.36 if _p35_short else 0.31))
        _vh = int(d * (0.40 if _p35_short else 0.34))
        _iy = (oy + int(d * 0.90) - _is // 2) if _p35_short else (oy + int(d * 0.73))
        short = (disc
                 + _parttext(0, oy + int(d * 0.24), w, int(d * 0.24), max(13, round(d * 20 / 92)), color, "%s", ["[COMPLICATION.TITLE]"])
                 + _parttext(0, _vy, w, _vh, ts, color, "%s", ["[COMPLICATION.TEXT]"])
                 + f'<PartImage x="{ox + (d - _is)//2}" y="{_iy}" width="{_is}" height="{_is}"><Variant mode="AMBIENT" target="alpha" value="170"/><Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]"/></PartImage>')
    long_bg = track  # LONG_TEXT carries the background arc, no disc
    long_ = (long_bg
             + _parttext(0, oy + int(d * 0.20), w, int(d * 0.24), max(13, round(d * 20 / 92)), color, "%s", ["[COMPLICATION.TITLE]"])
             + _parttext(0, oy + int(d * 0.44), w, int(d * 0.40), max(16, round(d * 26 / 92)), color, "%s", ["[COMPLICATION.TEXT]"]))
    _ms = int(d * 0.30) if bare_mono else int(d * 0.56); _mo = ox + (d - _ms)//2; _my = oy + (d - _ms)//2
    _tint = f' tintColor="{icon_tint}"' if icon_tint else ""
    mono = ("" if bare_mono else disc) + f'<PartImage x="{_mo}" y="{_my}" width="{_ms}" height="{_ms}"{_tint}><Variant mode="AMBIENT" target="alpha" value="170"/><Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]"/></PartImage>'
    small = ("" if bare_mono else disc) + f'<PartImage x="{_mo}" y="{_my}" width="{_ms}" height="{_ms}"{_tint}><Variant mode="AMBIENT" target="alpha" value="170"/><Image resource="[COMPLICATION.SMALL_IMAGE]"/></PartImage>'
    _ps = int(d * 0.707); _po = ox + (d - _ps)//2; _py = oy + (d - _ps)//2
    photo = f'<PartImage x="{_po}" y="{_py}" width="{_ps}" height="{_ps}"><Image resource="[COMPLICATION.PHOTO_IMAGE]"/></PartImage>'
    _ranged_text = _parttext(0, oy + int(d * 0.36), w, int(d * 0.40), ts, color, "%s", ["[COMPLICATION.TEXT]"])
    _gp_frac = "clamp([COMPLICATION.GOAL_PROGRESS_VALUE] / clamp([COMPLICATION.GOAL_PROGRESS_TARGET_VALUE], 1, 1000000), 0, 1)"
    _gp_progress = (f'<PartDraw x="{ox + _in}" y="{oy + _in}" width="{d - 2*_in}" height="{d - 2*_in}">'
                    f'<Arc centerX="{(d - 2*_in)/2}" centerY="{(d - 2*_in)/2}" width="{d - 2*_in - _ring_th}" height="{d - 2*_in - _ring_th}" startAngle="{arc_start}" endAngle="{arc_start + arc_sweep}">'
                    f'<Transform target="endAngle" value="{_start_pfx}{_gp_frac} * {arc_sweep}"/>'
                    f'<Stroke color="{_ring_col}" thickness="{_ring_th}" cap="ROUND"/></Arc></PartDraw>')
    _gp_ind = (f'<Group name="ind" x="0" y="0" width="{w}" height="{h}" pivotX="0.5" pivotY="0.5"><Transform target="angle" value="{_start_pfx}{_gp_frac} * {arc_sweep}"/>'
               f'<PartDraw x="{ox + d//2 - _ro}" y="{oy + _in}" width="{2*_ro}" height="{2*_ro}"><Ellipse x="0" y="0" width="{2*_ro}" height="{2*_ro}"><Fill color="#FF000000"/></Ellipse>'
               f'<Ellipse x="{_ro - _ri}" y="{_ro - _ri}" width="{2*_ri}" height="{2*_ri}"><Fill color="{_ring_col}"/></Ellipse></PartDraw></Group>')
    ranged = track + progress + _ind + _ranged_text
    goal_prog = track + _gp_progress + _gp_ind + _ranged_text
    weighted = track + _ranged_text
    return (f'<Complication type="SHORT_TEXT">{short}</Complication><Complication type="LONG_TEXT">{long_}</Complication>'
            f'<Complication type="MONOCHROMATIC_IMAGE">{mono}</Complication><Complication type="SMALL_IMAGE">{small}</Complication>'
            f'<Complication type="PHOTO_IMAGE">{photo}</Complication><Complication type="RANGED_VALUE">{ranged}</Complication>'
            f'<Complication type="GOAL_PROGRESS">{goal_prog}</Complication><Complication type="WEIGHTED_ELEMENTS">{weighted}</Complication>')

def time_bulb_types(s, kind):
    # TimeInTime bulbs (traced from the stock preview): a pale-pink
    # ring (weather full, heart with a bottom gap for its glyph), a
    # white indicator dot on the ring (weather 40deg, heart 300deg,
    # WFF angles 0=top clockwise), value over the provider glyph.
    _types = comp_types(s, s, "#FFFFFFFF", 26, bulb=("#FF1E181C", ["#FFFFCAED"], 10))
    _aw = s - 13; _ac = (s - 6) / 2; _th = max(8, round(s * 12 / 118))
    _dxw = int(s/2 + (s/2 - 6) * 0.643 - 9); _dyw = int(s/2 - (s/2 - 6) * 0.766 - 9)
    _dxh = int(s/2 + (s/2 - 6) * -0.866 - 9); _dyh = int(s/2 - (s/2 - 6) * 0.5 - 9)
    if kind == "weather":
        _arc = (f'<PartDraw x="3" y="3" width="{s-6}" height="{s-6}"><Arc centerX="{_ac}" centerY="{_ac}" width="{_aw}" height="{_aw}" startAngle="0" endAngle="360"><Stroke color="#FFFFCAED" thickness="{_th}" cap="ROUND"/></Arc></PartDraw>'
                f'<PartDraw x="{_dxw}" y="{_dyw}" width="18" height="18"><Ellipse x="0" y="0" width="18" height="18"><Fill color="#FF000000"/></Ellipse><Ellipse x="2" y="2" width="14" height="14"><Fill color="#FFFFFFFF"/></Ellipse></PartDraw>')
    else:
        _arc = (f'<PartDraw x="3" y="3" width="{s-6}" height="{s-6}"><Arc centerX="{_ac}" centerY="{_ac}" width="{_aw}" height="{_aw}" startAngle="200" endAngle="520"><Stroke color="#FFFFCAED" thickness="{_th}" cap="ROUND"/></Arc></PartDraw>'
                f'<PartDraw x="{_dxh}" y="{_dyh}" width="18" height="18"><Ellipse x="0" y="0" width="18" height="18"><Fill color="#FF000000"/></Ellipse><Ellipse x="2" y="2" width="14" height="14"><Fill color="#FFFFFFFF"/></Ellipse></PartDraw>')
    _short = (f'<PartDraw x="0" y="0" width="{s}" height="{s}"><Ellipse x="0" y="0" width="{s}" height="{s}"><Fill color="#FF000000"/></Ellipse></PartDraw>'
              + _arc
              + _parttext(0, s//6, s, 44, 30, "#FFFFFFFF", "%s", ["[COMPLICATION.TEXT]"])
              + f'<PartImage x="{s//2 - 14}" y="{s - 42}" width="28" height="28"><Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]"/></PartImage>')
    _pre, _rest = _types.split('<Complication type="SHORT_TEXT">', 1)
    _old, _post = _rest.split('</Complication>', 1)
    return _pre + '<Complication type="SHORT_TEXT">' + _short + '</Complication>' + _post

def slot_elements(spec, slug=None):
    global _CUR_BULB; _CUR_BULB = spec.get("bulb")
    out = []
    providers = {"hr": "EMPTY", "steps": "EMPTY", "weather": "EMPTY", "comp_hr": "EMPTY", "comp_steps": "EMPTY"}
    for i, slot in enumerate(spec.get("slots", [])):
        x, y, s, kind = slot[:4]
        _bulb = None
        if isinstance(spec.get("bulb"), tuple):
            _bd, _brings, _bth = spec["bulb"]
            _th = (7 if s < 100 else 8 if s < 125 else 10) if spec.get("dial") == "active" else _bth
            _bulb = (_bd, _brings[i % len(_brings)], _th)
        elif isinstance(spec.get("bulb"), str):
            _bulb = spec["bulb"]
        if kind == "icon_hr":
            # Stock Analog Arcs top bulb: provider icon only, no value.
            provider = "EMPTY"
            inner = f'<PartImage x="{s//2 - 20}" y="{s//2 - 20}" width="40" height="40"><Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]"/></PartImage>'
            out.append(f'<ComplicationSlot slotId="{i}" x="{x}" y="{y}" width="{s}" height="{s}" supportedTypes="{ALL_SLOT_TYPES}"><DefaultProviderPolicy defaultSystemProvider="{provider}" defaultSystemProviderType="MONOCHROMATIC_IMAGE"/><BoundingOval x="0" y="0" width="{s}" height="{s}"/>{comp_types(s, s, "#FFFFFFFF", 26, short_inner=inner, style=spec.get("bulb_style", "stock"))}</ComplicationSlot>')
            continue
        if kind == "weather":
            # TimeInTime top bulb (stock): pink arc track + value over provider glyph.
            _ring = (f'<PartDraw x="3" y="3" width="{s-6}" height="{s-6}"><Arc centerX="{(s-6)//2}" centerY="{(s-6)//2}" width="{s-13}" height="{s-13}" startAngle="0" endAngle="360"><Stroke color="#33F48FB1" thickness="7" cap="ROUND"/></Arc></PartDraw>') if spec.get("dial") == "timeintime" else ""
            inner = (_ring + _parttext(0, s//6, s, 44, 30 if s < 120 else 38, "#FFFFFFFF", "%s", ["[COMPLICATION.TEXT]"])
                     + f'<PartImage x="{s//2 - 14}" y="{s - 42}" width="28" height="28"><Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]"/></PartImage>')
            if spec.get("dial") == "timeintime":
                out.append(f'<ComplicationSlot slotId="{i}" x="{x}" y="{y}" width="{s}" height="{s}" supportedTypes="{ALL_SLOT_TYPES}"><DefaultProviderPolicy defaultSystemProvider="EMPTY" defaultSystemProviderType="SHORT_TEXT"/><BoundingOval x="0" y="0" width="{s}" height="{s}"/>{time_bulb_types(s, "weather")}</ComplicationSlot>')
                continue
            out.append(f'<ComplicationSlot slotId="{i}" x="{x}" y="{y}" width="{s}" height="{s}" supportedTypes="{ALL_SLOT_TYPES}"><DefaultProviderPolicy defaultSystemProvider="EMPTY" defaultSystemProviderType="SHORT_TEXT"/><BoundingOval x="0" y="0" width="{s}" height="{s}"/>{comp_types(s, s, "#FFFFFFFF", 26, short_inner=inner, style=spec.get("bulb_style", "stock"), bulb=_bulb if spec.get("dial") == "timeintime" else None)}</ComplicationSlot>')
            continue
        if kind in ("comp_hr", "comp_steps", "hr", "steps"):
            # Adventure bulbs show value + provider icon together
            # (orig previews); keep them in one combined layout and keep
            # Adventure's flavour colour on the value text. Track's bulb
            # is the opposite order (stock: shoe glyph over the count).
            provider = providers[kind]
            # Adventure bulb values are white on the stock preview (the
            # flavour colour lives on the time and the bottom icon only).
            tcol = "#FFFFFFFF" if spec.get("dial") == "adventure" else ("[CONFIGURATION.themeColor.0]" if spec.get("flavor") else "#FFFFFFFF")
            if spec.get("dial") == "track":
                inner = (f'<PartImage x="{s//2 - 14}" y="{s//6}" width="28" height="28"><Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]"/></PartImage>'
                         + _parttext(0, s//2 - 2, s, 44, 26, tcol, "%s", ["[COMPLICATION.TEXT]"]))
                out.append(f'<ComplicationSlot slotId="{i}" x="{x}" y="{y}" width="{s}" height="{s}" supportedTypes="{ALL_SLOT_TYPES}"><DefaultProviderPolicy defaultSystemProvider="EMPTY" defaultSystemProviderType="SHORT_TEXT"/><BoundingOval x="0" y="0" width="{s}" height="{s}"/>{comp_types(s, s, tcol, 26, short_inner=inner, style=spec.get("bulb_style", "stock"))}</ComplicationSlot>')
                continue
            _ring = (f'<PartDraw x="3" y="3" width="{s-6}" height="{s-6}"><Arc centerX="{(s-6)//2}" centerY="{(s-6)//2}" width="{s-13}" height="{s-13}" startAngle="0" endAngle="360"><Stroke color="#33F48FB1" thickness="7" cap="ROUND"/></Arc></PartDraw>') if spec.get("dial") == "timeintime" else ""
            _style = spec.get("bulb_style", "stock")
            inner = (_ring + _parttext(0, s//6, s, 52, 30 if s < 120 else 38, tcol, "%s", ["[COMPLICATION.TEXT]"])
                     + f'<PartImage x="{s//2 - 14}" y="{s - 42}" width="28" height="28"><Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]"/></PartImage>')
            out.append(f'<ComplicationSlot slotId="{i}" x="{x}" y="{y}" width="{s}" height="{s}" supportedTypes="{ALL_SLOT_TYPES}"><DefaultProviderPolicy defaultSystemProvider="{provider}" defaultSystemProviderType="SHORT_TEXT"/><BoundingOval x="0" y="0" width="{s}" height="{s}"/>{comp_types(s, s, tcol, 26, short_inner=inner, framed=spec.get("dial") in ("analog", "arcs"), style=_style, bulb=_bulb if spec.get("dial") == "timeintime" else None)}</ComplicationSlot>')
            continue
        if kind == "ring_hr":
            # Large Scale: value sits inside the static bg progress ring;
            # a real slot keeps the ring metaphor while letting the user
            # pick the provider (default stays heart rate).
            provider = "EMPTY"
            # Stock Large Scale: value centred in the ring, provider
            # icon (heart) below it -- not the generic icon-over-value.
            inner = ((f'<PartDraw x="3" y="3" width="{s-6}" height="{s-6}"><Arc centerX="{(s-6)//2}" centerY="{(s-6)//2}" width="{s-13}" height="{s-13}" startAngle="200" endAngle="510"><Stroke color="#3380FDD5" thickness="16" cap="ROUND"/></Arc></PartDraw>'
                       f'<PartDraw x="3" y="3" width="{s-6}" height="{s-6}"><Arc centerX="{(s-6)//2}" centerY="{(s-6)//2}" width="{s-13}" height="{s-13}" startAngle="200" endAngle="510">'
                       f'<Transform target="endAngle" value="200 + clamp(([COMPLICATION.RANGED_VALUE_VALUE] - [COMPLICATION.RANGED_VALUE_MIN]) * 455 / clamp([COMPLICATION.RANGED_VALUE_MAX] - [COMPLICATION.RANGED_VALUE_MIN], 1, 1000000), 0, 310)"/>'
                       f'<Stroke color="#FF80FDD5" thickness="16" cap="ROUND"/></Arc></PartDraw>'
                       f'<Group name="ind" x="0" y="0" width="{s}" height="{s}" pivotX="0.5" pivotY="0.5"><Transform target="angle" value="200 + ([COMPLICATION.RANGED_VALUE_VALUE] - [COMPLICATION.RANGED_VALUE_MIN]) * 180 / clamp([COMPLICATION.RANGED_VALUE_MAX] - [COMPLICATION.RANGED_VALUE_MIN], 1, 1000000)"/>'
                       f'<PartDraw x="{s//2 - 10}" y="3" width="20" height="20"><Ellipse x="0" y="0" width="20" height="20"><Fill color="#FF000000"/></Ellipse><Ellipse x="3" y="3" width="14" height="14"><Fill color="#FFFFFFFF"/></Ellipse></PartDraw></Group>')
                     + _parttext(0, s//2 - 36, s, 60, 44, "#FFFFFFFF", "%s", ["[COMPLICATION.TEXT]"])
                     + f'<PartImage x="{s//2 - 15}" y="{s - 56}" width="30" height="30"><Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]"/></PartImage>')
            out.append(f'<ComplicationSlot slotId="{i}" x="{x}" y="{y}" width="{s}" height="{s}" supportedTypes="{ALL_SLOT_TYPES}"><DefaultProviderPolicy defaultSystemProvider="{provider}" defaultSystemProviderType="SHORT_TEXT"/><BoundingOval x="0" y="0" width="{s}" height="{s}"/>{comp_types(s, s, "#FFFFFFFF", 40, short_inner=inner, style="ring", ring_color="#FF80FDD5")}</ComplicationSlot>')
            continue
        if kind == "date_slot":
            # Editable date bubble (TimeInTime centre-right circle):
            # a real slot with a DATE default, not static text, so the
            # stock editor can reassign it like the other two bubbles.
            out.append(f'<ComplicationSlot slotId="{i}" x="{x}" y="{y}" width="{s}" height="{s}" supportedTypes="{ALL_SLOT_TYPES}"><DefaultProviderPolicy defaultSystemProvider="EMPTY" defaultSystemProviderType="SHORT_TEXT"/><BoundingOval x="0" y="0" width="{s}" height="{s}"/>{comp_types(s, s, style=spec.get("bulb_style", "stock"), bulb=_bulb if spec.get("dial") == "timeintime" else None)}</ComplicationSlot>')
            continue
        if kind == "date":
            out.append(_parttext(x, y + s//2 - 20, s, 40, 26, "#FFFFFFFF", "%s %s", ["[MONTH_S]", "[DAY_Z]"]))
            continue
        if kind == "sec":
            # Box must hold the 52px font metrics (~63px), not 48px.
            out.append(_parttext(x, y + s//2 - 38, s, 76, spec.get("sec_size", 59), spec.get("sec_color", "#FFFFFFFF"), "%s", ["[SECOND_Z]"], ambient=0))
            continue
        provider = "EMPTY"  # no defaults: the user picks every provider
        if spec.get("dial") == "arcs":
            # Right bulb is the stock date bulb: centred text, no icon
            # stacked above it (a date value clipped by an icon row).
            inner = _parttext(0, s//2 - 20, s, 40, 22, "#FFFFFFFF", "%s", ["[COMPLICATION.TEXT]"])
            out.append(f'<ComplicationSlot slotId="{i}" x="{x}" y="{y}" width="{s}" height="{s}" supportedTypes="{ALL_SLOT_TYPES}"><DefaultProviderPolicy defaultSystemProvider="{provider}" defaultSystemProviderType="SHORT_TEXT"/><BoundingOval x="0" y="0" width="{s}" height="{s}"/>{comp_types(s, s, "#FFFFFFFF", 26, short_inner=inner, style=spec.get("bulb_style", "stock"))}</ComplicationSlot>')
            continue
        if spec.get("dial") == "rotation":
            # Stock bulb types (APK res/kk.xml bulb_supported_types
            # 0x7f120161): WEIGHTED_ELEMENTS|GOAL_PROGRESS|RANGED_VALUE|
            # SHORT_TEXT|MONOCHROMATIC_IMAGE|SMALL_IMAGE -- no
            # LONG_TEXT/PHOTO_IMAGE, so those layouts are stripped.
            # Bulb internals are the opaque versioned provider (jse
            # smali cases 5-8: only iju.d = rwf_id_rotation_*_bulb_
            # complication and iju.f = google_sans_bold), so the
            # generic layout stands; text colour follows the slot.
            # Bounds (res/kk.xml, 192 grid x2.34375): left 36,74,80,
            # 118 -> 84,173,103; top 74,36,118,80 -> 173,84,103;
            # right 112,74,156,118 -> 263,173,103; bottom 74,112,
            # 118,156 -> 173,263,103 (SPEC slots, already exact).
            inner = _parttext(0, 10, s, 50, 34, "#FF000000", "%s", ["[COMPLICATION.TEXT]"])
            _types = comp_types(s, s, "#FF000000", 26, short_inner=inner, bulb=_bulb)
            _keep = ("SHORT_TEXT", "MONOCHROMATIC_IMAGE", "SMALL_IMAGE", "RANGED_VALUE", "GOAL_PROGRESS", "WEIGHTED_ELEMENTS")
            _parts = []
            for _t in _keep:
                _m = _types.split(f'<Complication type="{_t}">')
                if len(_m) > 1: _parts.append(f'<Complication type="{_t}">' + _m[1].split('</Complication>')[0] + '</Complication>')
            out.append(f'<ComplicationSlot slotId="{i}" x="{x}" y="{y}" width="{s}" height="{s}" supportedTypes="SHORT_TEXT MONOCHROMATIC_IMAGE SMALL_IMAGE RANGED_VALUE GOAL_PROGRESS WEIGHTED_ELEMENTS"><DefaultProviderPolicy defaultSystemProvider="{provider}" defaultSystemProviderType="SHORT_TEXT"/><BoundingOval x="0" y="0" width="{s}" height="{s}"/>{"".join(_parts)}</ComplicationSlot>')
            continue
        if spec.get("dial") == "analog":
            # Stock Analog bulb: no disc, accent ring track + progress
            # (complication-bulb arc) around the value, provider icon
            # below. Black disc blends with the black dial.
            _all = comp_types(s, s, bulb=("#FF000000", ["#FFA2C2F7"], 7))
            _keep = ("SHORT_TEXT", "MONOCHROMATIC_IMAGE", "SMALL_IMAGE", "RANGED_VALUE", "GOAL_PROGRESS", "WEIGHTED_ELEMENTS")
            _parts = []
            for _t in _keep:
                _m = _all.split(f'<Complication type="{_t}">')
                if len(_m) > 1: _parts.append(f'<Complication type="{_t}">' + _m[1].split('</Complication>')[0] + '</Complication>')
            out.append(f'<ComplicationSlot slotId="{i}" x="{x}" y="{y}" width="{s}" height="{s}" supportedTypes="{" ".join(_keep)}"><DefaultProviderPolicy defaultSystemProvider="{provider}" defaultSystemProviderType="SHORT_TEXT"/><BoundingOval x="0" y="0" width="{s}" height="{s}"/>{"".join(_parts)}</ComplicationSlot>')
            continue
        _ptype = "PHOTO_IMAGE" if slug == "ink" else ("MONOCHROMATIC_IMAGE" if (spec.get("dial") == "reveal" and i == 5) else "SHORT_TEXT")
        _types = comp_types(s, s, style=spec.get("bulb_style", "stock"), bulb=_bulb if spec.get("dial") in ("active", "corsa", "reveal") else None, arc_start=spec.get("arc_start", 0), arc_sweep=spec.get("arc_sweep", 360))
        if slug == "colorform":
            # Stock bulb lives only in the Horizontal layout
            # (bananafonts main.css:236); the Stacked layout shows
            # no bulb, so gate every layout's content on it.
            _types = _wrap_comps_layout(_types, f"clay{i}", "horizontal")
        out.append(f'<ComplicationSlot slotId="{i}" x="{x}" y="{y}" width="{s}" height="{s}" supportedTypes="{ALL_SLOT_TYPES}"><DefaultProviderPolicy defaultSystemProvider="{provider}" defaultSystemProviderType="{_ptype}"/><BoundingOval x="0" y="0" width="{s}" height="{s}"/>{_types}</ComplicationSlot>')
    return "".join(out)
DATEWIN = {"pilot": (342, 205, 61, 41), "pilot_bold": (342, 205, 61, 41), "analog_bold": (328, 200, 81, 53), "field": (140, 290, 170, 50)}  # pilot/pilotbold: jrd.b/jrl.b RectF(145.83,87.5,171.83,105); analogbold: ixm.b RectF(139.93,85.2,174.37,107.72); x2.34375
def datewin_slot(slug):
    # Stock 3-o'clock / Field date windows show one centred date value.
    # The generic icon-over-value layout shrinks and offsets that value
    # in a ~50px-high box on device, so date windows get text-only
    # SHORT_TEXT, title-over-text LONG_TEXT and centred image types.
    x, y, w, h = DATEWIN[slug]
    color = "#FFD1ABE3" if slug == "field" else "[CONFIGURATION.themeColor.1]" if slug == "analog_bold" else "#FFFFFFFF"
    ts = 30 if slug == "field" else 24 if h >= 50 else 22
    short = _parttext(0, (h - 40)//2, w, 40, ts, color, "%s", ["[COMPLICATION.TEXT]"])
    long_ = (_parttext(0, 2, w, 20, 12, color, "%s", ["[COMPLICATION.TITLE]"])
             + _parttext(0, h//2 - 2, w, 26, 17, color, "%s", ["[COMPLICATION.TEXT]"]))
    isz = min(30, h - 16)
    mono = f'<PartImage x="{(w - isz)//2}" y="{(h - isz)//2}" width="{isz}" height="{isz}"><Variant mode="AMBIENT" target="alpha" value="170"/><Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]"/></PartImage>'
    small = mono.replace("MONOCHROMATIC_IMAGE", "SMALL_IMAGE")
    photo = f'<PartImage x="0" y="0" width="{w}" height="{h}"><Image resource="[COMPLICATION.PHOTO_IMAGE]"/></PartImage>'
    ranged = _parttext(0, (h - 40)//2, w, 40, ts, color, "%s", ["[COMPLICATION.TEXT]"])
    types = (f'<Complication type="SHORT_TEXT">{short}</Complication><Complication type="LONG_TEXT">{long_}</Complication>'
             f'<Complication type="MONOCHROMATIC_IMAGE">{mono}</Complication><Complication type="SMALL_IMAGE">{small}</Complication>'
             f'<Complication type="PHOTO_IMAGE">{photo}</Complication><Complication type="RANGED_VALUE">{ranged}</Complication>')
    return (f'<ComplicationSlot slotId="datewin" x="{x}" y="{y}" width="{w}" height="{h}" supportedTypes="{ALL_SLOT_TYPES}">'
            f'<DefaultProviderPolicy defaultSystemProvider="EMPTY" defaultSystemProviderType="SHORT_TEXT"/>'
            f'<BoundingBox x="0" y="0" width="{w}" height="{h}"/>{types}</ComplicationSlot>')
def digit_part(x, y, w, h, size, color, expr, weight="BOLD"):
    _bf = _CUR_SLUG[0] in BF_USE_FACES
    if _bf and _CUR_SLUG[0] == "create":
        color = "#FFFFFFFF"  # fur colour is baked into the glyph bitmaps
    return _parttext(x, y, w, h, size, color, "%d", [expr], weight=weight, bf=_bf)
def bold_digit_row(fmt, x, y, w, h, size, color):
    # BoldUtility stacked digits are tabular in stock (GoogleSansFlex-stacked:
    # every digit advance 93 at size150, ink centres at pair centre-2 +/-45,
    # ink centre 6px above the pair-box centre, measured on the stock preview).
    # One PartText per digit keeps the live face tabular with the shipped
    # proportional instance; a single hh/mm DigitalClock cannot.
    cx, cy = x + w // 2 - 2, y + h // 2 - (1 if fmt == "hh" else 4)  # stock ink centres 125/314 (row spacing 189, not 192)
    def cell(dx, expr):
        return digit_part(dx - 71, cy - 96, 142, 192, size, color, expr)
    if fmt == "mm":
        return cell(cx - 45, "floor([MINUTE]/10)") + cell(cx + 45, "[MINUTE]%10")
    tens12 = (f'<Condition><Expressions><Expression name="bht">[HOUR_1_12] &gt;= 10</Expression></Expressions>'
              f'<Compare expression="bht">{cell(cx - 45, "floor([HOUR_1_12]/10)")}</Compare></Condition>')
    row12 = tens12 + cell(cx + 45, "[HOUR_1_12]%10")
    row24 = cell(cx - 45, "floor([HOUR_0_23]/10)") + cell(cx + 45, "[HOUR_0_23]%10")
    return (f'<Condition><Expressions><Expression name="bq12">[IS_24_HOUR_MODE] == 0</Expression>'
            f'<Expression name="bq24">[IS_24_HOUR_MODE] == 1</Expression></Expressions>'
            f'<Compare expression="bq12">{row12}</Compare><Compare expression="bq24">{row24}</Compare></Condition>')
def tab_digit_row(fmt, x, y, w, h, size, color, cell=76, cy_off=-4):
    # Tabular (tnum) stacked rows: one PartText per digit in a cell of
    # '0'-advance width, so a narrow '1' keeps the pair width the stock
    # tnum clock shows. cy_off centres the ink on the stock ink centre.
    cx, cy = x + w // 2, y + h // 2 + cy_off
    def cellpart(dx, expr):
        return digit_part(dx - int(size * 0.95) // 2, cy - int(size * 1.28) // 2, int(size * 0.95), int(size * 1.28), size, color, expr)
    if fmt == "mm":
        return cellpart(cx - cell // 2, "floor([MINUTE]/10)") + cellpart(cx + cell // 2, "[MINUTE]%10")
    tens12 = (f'<Condition><Expressions><Expression name="wht">[HOUR_1_12] &gt;= 10</Expression></Expressions>'
              f'<Compare expression="wht">{cellpart(cx - cell // 2, "floor([HOUR_1_12]/10)")}</Compare></Condition>')
    row12 = tens12 + cellpart(cx + cell // 2, "[HOUR_1_12]%10")
    row24 = cellpart(cx - cell // 2, "floor([HOUR_0_23]/10)") + cellpart(cx + cell // 2, "[HOUR_0_23]%10")
    return (f'<Condition><Expressions><Expression name="wq12">[IS_24_HOUR_MODE] == 0</Expression>'
            f'<Expression name="wq24">[IS_24_HOUR_MODE] == 1</Expression></Expressions>'
            f'<Compare expression="wq12">{row12}</Compare><Compare expression="wq24">{row24}</Compare></Condition>')
def quad_elements(x, y, w, h, size, colors, pad12=False, weight="BOLD", font_size=None):
    dw, dh = w // 2, h // 2
    _bw, _bh = int(size * 0.95), int(size * 1.28)
    _fsz = font_size if font_size is not None else size
    _orig_digit_part = digit_part
    def _cell(cx, cy, col, expr, weight="BOLD"):
        return _orig_digit_part(cx - _bw//2, cy - _bh//2, _bw, _bh, _fsz, col, expr, weight)
    try:
        globals()["digit_part"] = lambda px, py, pw, ph, psz, col, expr, weight="BOLD": _cell(px + pw//2, py + ph//2, col, expr, weight)
        return _quad_body(x, y, w, h, size, colors, dw, dh, pad12, weight)
    finally:
        globals()["digit_part"] = _orig_digit_part
def _quad_body(x, y, w, h, size, colors, dw, dh, pad12=False, weight="BOLD"):
    minutes = (digit_part(x, y + dh, dw, dh, size, colors[2], "floor([MINUTE]/10)", weight)
               + digit_part(x + dw, y + dh, dw, dh, size, colors[3], "[MINUTE]%10", weight))
    ht12 = digit_part(x, y, dw, dh, size, colors[0], "floor([HOUR_1_12]/10)", weight)
    if not pad12:
        ht12 = (f'<Condition><Expressions><Expression name="ht">[HOUR_1_12] &gt;= 10</Expression></Expressions>'
                f'<Compare expression="ht">{ht12}</Compare></Condition>')
    quad12 = ht12 + digit_part(x + dw, y, dw, dh, size, colors[1], "[HOUR_1_12]%10", weight) + minutes
    quad24 = (digit_part(x, y, dw, dh, size, colors[0], "floor([HOUR_0_23]/10)", weight)
              + digit_part(x + dw, y, dw, dh, size, colors[1], "[HOUR_0_23]%10", weight) + minutes)
    return (f'<Condition><Expressions><Expression name="q12">[IS_24_HOUR_MODE] == 0</Expression>'
            f'<Expression name="q24">[IS_24_HOUR_MODE] == 1</Expression></Expressions>'
            f'<Compare expression="q12">{quad12}</Compare><Compare expression="q24">{quad24}</Compare></Condition>')
WORDS = ["Twelve","One","Two","Three","Four","Five","Six","Seven","Eight","Nine","Ten","Eleven"]
def _minute_word(v):
    small = ["Zero","One","Two","Three","Four","Five","Six","Seven","Eight","Nine","Ten","Eleven","Twelve","Thirteen","Fourteen","Fifteen","Sixteen","Seventeen","Eighteen","Nineteen"]
    if v < 20: return small[v]
    tens = ["","","Twenty","Thirty","Forty","Fifty"][v // 10]
    return tens + (" " + small[v % 10] if v % 10 else "")
def prime_elements():
    # Stock WordClock (jtm.java:90-205): one element, bounds
    # RectF(17,78,175,118) on the 192 grid (jtn.java:40) -> x40 w370,
    # base size 32 -> 75px (jtn.java:43), line step 32*1.125=36 ->
    # 84px (jsz.java:278), google_sans_bold -> BOLD. Three lines around
    # the bounds centre (225,230): hour LEFT on L1, tens/"Oh" LEFT on
    # L2, unit/"Clock" RIGHT on L3; a single-word minute (10-19 and
    # round tens) sits on the half-step line L3' (jtm.java:145-205).
    # Words: hour i[] and tens j[] tables (jtm.java:39-89, resources
    # wordclock_* in rwf.apk); minute colour is hard-coded white
    # (jtm.java:98,105), hour colour is colourway color-b.
    # 24h/hour-0 (jtm.b smali, apkanalyzer dex code --class jtm):
    # is24HourFormat branches at :cond_28/:goto_36 (ipe path builds
    # Lmce(0,23) via Limz.c() in 24h, Lmce(1,12) via Limz.b() in 12h)
    # and at :cond_24a-:cond_24d (canvas path: 12h does hour-=12 when
    # hour>12 and maps hour 0 -> 12). e(I) returns i[i] for i<=19,
    # g(20)=j[2] for 20 and f(i)+" "+g(i) above, so 24h hour words are
    # i[0..19]="Oh".."Nineteen" (wordclock_zero 0x7f1205c1 = "Oh"),
    # 20="Twenty", 21-23="Twenty One/Two/Three". Over-wide words
    # (measureText > bounds width in jtm.b :cond_6d/:cond_1df) shrink
    # by 0.75: 75 -> 56px (0.75f at jtm.b p2, 0.5625f second ladder
    # step only on the non-ipe canvas path).
    _HC = "[CONFIGURATION.themeColor.0]"; _MC = "#FFFFFFFF"
    def _row(y, size, color, word, align):
        return _parttext(40, y, 370, 100, size, color, word, [], align, ambient=255, weight="BOLD")
    def _hrow(word):
        return _row(96, 56 if len(word) > 8 else 75, _HC, word, "START")
    out = []
    _iwords = ["Oh", "One", "Two", "Three", "Four", "Five", "Six", "Seven", "Eight", "Nine", "Ten", "Eleven", "Twelve", "Thirteen", "Fourteen", "Fifteen", "Sixteen", "Seventeen", "Eighteen", "Nineteen"]
    _h24 = _iwords + ["Twenty", "Twenty One", "Twenty Two", "Twenty Three"]
    exprs24 = "".join(f'<Expression name="g{v}">[HOUR_0_23] == {v}</Expression>' for v in range(24))
    comps24 = "".join(f'<Compare expression="g{v}">{_hrow(_h24[v])}</Compare>' for v in range(24))
    cond24 = f'<Condition><Expressions>{exprs24}</Expressions>{comps24}</Condition>'
    exprs = "".join(f'<Expression name="h{v}">[HOUR_1_12] == {v}</Expression>' for v in range(1, 13))
    comps = "".join(f'<Compare expression="h{v}">{_hrow(WORDS[v % 12])}</Compare>' for v in range(1, 13))
    cond12 = f'<Condition><Expressions>{exprs}</Expressions>{comps}</Condition>'
    out.append(f'<Condition><Expressions><Expression name="is24">[IS_24_HOUR_MODE] == 1</Expression><Expression name="is12">[IS_24_HOUR_MODE] == 0</Expression></Expressions><Compare expression="is24">{cond24}</Compare><Compare expression="is12">{cond12}</Compare></Condition>')
    _tens = ["", "Ten", "Twenty", "Thirty", "Forty", "Fifty"]
    exprs = "".join(f'<Expression name="m{v}">[MINUTE] == {v}</Expression>' for v in range(60))
    comps = ""
    for v in range(60):
        if v == 0:
            body = _row(180, 75, _MC, "Oh", "START") + _row(264, 75, _MC, "Clock", "END")
        elif v < 10:
            body = _row(180, 75, _MC, "Oh", "START") + _row(264, 75, _MC, ["Zero","One","Two","Three","Four","Five","Six","Seven","Eight","Nine"][v], "END")
        elif v < 20 or v % 10 == 0:
            _w = _minute_word(v)
            body = _row(222, 56 if len(_w) > 8 else 75, _MC, _w, "END")
        else:
            body = (_row(180, 75, _MC, _tens[v // 10], "START")
                    + _row(264, 75, _MC, ["Zero","One","Two","Three","Four","Five","Six","Seven","Eight","Nine"][v % 10], "END"))
        comps += f'<Compare expression="m{v}">{body}</Compare>'
    out.append(f'<Condition><Expressions>{exprs}</Expressions>{comps}</Condition>')
    return "".join(out)
def _layout_wrap(body, name, value):
    # ComplicationSlot is only valid as a direct Scene child, so
    # per-layout slot alternatives swap the slot *content* on the
    # layout configuration instead of moving the slot itself.
    return (f'<Condition><Expressions><Expression name="{name}">[CONFIGURATION.layout.0] == \'{value}\'</Expression></Expressions>'
            f'<Compare expression="{name}">{body}</Compare></Condition>')
def _wrap_comps_layout(types, name, value):
    # Wrap every Complication layout's contents in a layout Condition
    # (slots stay Scene-level; only their content is layout-gated).
    return re.sub(r'(<Complication type="[^"]+">)(.*?)(</Complication>)',
                  lambda m: m.group(1) + _layout_wrap(m.group(2), name + m.group(1)[20:28], value) + m.group(3), types)
def _track_body(cx, cy, aw, ah, sw):
    # One perimeter tracker (jtl): track arc, progress arc with a
    # Transform-driven endAngle, rotating indicator Group and the
    # value text. Geometry is slot-local: (cx, cy) is the arc centre,
    # aw/ah the centreline size, sw the sweep in degrees.
    _A0, _A1 = 13.263, f"{13.263 + sw:.3f}"
    _frac = "([COMPLICATION.RANGED_VALUE_VALUE] - [COMPLICATION.RANGED_VALUE_MIN]) / clamp([COMPLICATION.RANGED_VALUE_MAX] - [COMPLICATION.RANGED_VALUE_MIN], 1, 1000000)"
    _track = (f'<PartDraw x="0" y="0" width="450" height="450"><Arc centerX="{cx}" centerY="{cy}" width="{aw}" height="{ah}" startAngle="{_A0}" endAngle="{_A1}"><Stroke color="#FF26262B" thickness="22" cap="ROUND"/></Arc></PartDraw>')
    _prog = (f'<PartDraw x="0" y="0" width="450" height="450"><Arc centerX="{cx}" centerY="{cy}" width="{aw}" height="{ah}" startAngle="{_A0}" endAngle="{_A1}">'
             f'<Transform target="endAngle" value="{_A0} + {_frac} * {sw}"/><Stroke color="#FFBDBDC5" thickness="15" cap="ROUND"/></Arc></PartDraw>')
    _ind = (f'<Group name="trackInd" x="0" y="0" width="450" height="450" pivotX="0.5" pivotY="0.5"><Transform target="angle" value="{_A0} + {_frac} * {sw}"/>'
            f'<PartDraw x="{cx - 8}" y="{cy - ah // 2 - 8}" width="17" height="17"><Ellipse x="0" y="0" width="17" height="17"><Fill color="#FF000000"/></Ellipse>'
            f'<Ellipse x="4" y="4" width="8" height="8"><Fill color="#FFFFFFFF"/></Ellipse></PartDraw></Group>')
    return _track + _prog + _ind  # value text lives in the top bulb slot; arc slot must not double-paint it
def _track_slot(slot_id, cx, cy, aw, ah, layout_value=None):
    _body = _track_body(cx, cy, aw, ah, 333.474)
    if layout_value: _body = _layout_wrap(_body, "lay" + slot_id, layout_value)
    return (f'<ComplicationSlot slotId="{slot_id}" x="0" y="0" width="450" height="450" supportedTypes="RANGED_VALUE GOAL_PROGRESS">'
            f'<DefaultProviderPolicy defaultSystemProvider="EMPTY" defaultSystemProviderType="RANGED_VALUE"/>'
            f'<BoundingArc centerX="{cx}" centerY="{cy}" width="{aw + 22}" height="{ah + 22}" thickness="22" startAngle="13.263" endAngle="346.737"/>'
            f'<Complication type="RANGED_VALUE">{_body}</Complication><Complication type="GOAL_PROGRESS">{_body}</Complication></ComplicationSlot>')
def track_arc_slot():
    # Track perimeter tracker (jtl smali): single tracker, start
    # 13.263 sweep 333.474 (26.526 gap at top), 22px stroke, 17px
    # indicator; track colour is progress #BDBDC5 darkened x0.7.
    return _track_slot("trackArc", 225, 225, 436, 436, "stacked")
def track_dual_slots():
    # Dual trackers (stock tracker_2/double layout, jtc.k(2)): two
    # half-width elliptical trackers, left and right. Each is its
    # own slot; the layout ListConfiguration makes them alternatives
    # to the single stacked tracker, never simultaneous with it.
    return (_track_slot("trackLeft", 112, 225, 190, 428, "linear")
            + _track_slot("trackRight", 338, 225, 190, 428, "linear"))
def prime_slot():
    # Stock top linear slot (APK res/HY.xml watch_face_wordclock):
    # bounds left50 top16 right144 bottom30 on 192 grid -> 117,38,220x33;
    # types SHORT_TEXT|WEIGHTED_ELEMENTS|GOAL_PROGRESS|RANGED_VALUE|
    # MONOCHROMATIC_IMAGE (linear_supported_types). EMPTY by repo rule.
    _all = comp_types(220, 33, "#FFFFFFFF", 26)
    _keep = ("SHORT_TEXT", "WEIGHTED_ELEMENTS", "GOAL_PROGRESS", "RANGED_VALUE", "MONOCHROMATIC_IMAGE")
    _parts = []
    for _t in _keep:
        _m = _all.split(f'<Complication type="{_t}">')
        if len(_m) > 1:
            _part = f'<Complication type="{_t}">' + _m[1].split('</Complication>')[0] + '</Complication>'
            if _t == "SHORT_TEXT": _part = _part.replace('<PartImage x="10" y="7" width="18" height="18"><Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]"/></PartImage>', '')
            _parts.append(_part)
    return (f'<ComplicationSlot slotId="0" x="117" y="38" width="220" height="33" supportedTypes="{" ".join(_keep)}">'
            f'<DefaultProviderPolicy defaultSystemProvider="EMPTY" defaultSystemProviderType="SHORT_TEXT"/>'
            f'<BoundingBox x="0" y="0" width="220" height="33"/>{"".join(_parts)}</ComplicationSlot>')
ARC_SLOTS = {
    # slug: (outer size, stroke thickness, progress colour) on the 450 canvas,
    # scaled from the stock ComplicationArc geometry (start 15, sweep 60
    # per quadrant, quadrants at 0/90/180/270 with 0 at 12 o'clock).
    "modular": (432, 11, ["#FF66E58A", "#FFFF6E6E", "#FF66E58A", "#FFFFE664"]), "active": (416, 13, "#FFFF7E9C"),
    "bold_utility": (414, 18, "#FF8A9AFF"), "concentric": (355, 4, "#FFD8C4AC"),
    "expedition": (379, 6, "#FF91AE83"),
}
def _arc_circ(size, mid, sweep, font, color, expr, flip_mid=None):
    # Stock ComplicationArc textArc: r = 50% - 6 of the container,
    # bottom quadrants flipped (text runs counter-clockwise).
    flip = 90 < (flip_mid if flip_mid is not None else mid) < 270
    a0, a1 = (mid + sweep // 2, mid - sweep // 2) if flip else (mid - sweep // 2, mid + sweep // 2)
    direction = "COUNTER_CLOCKWISE" if flip else "CLOCKWISE"
    return (f'<PartText x="0" y="0" width="{size}" height="{size}"><TextCircular centerX="{size/2}" centerY="{size/2}" width="{size + 18}" height="{size + 18}" '
            f'startAngle="{a0}" endAngle="{a1}" direction="{direction}" align="CENTER">'
            f'<Font family="facefont" size="{font}" weight="BOLD" color="{color}">'
            f'<Template><![CDATA[%s]]><Parameter expression="{expr}"/></Template></Font></TextCircular></PartText>')
def arc_slots(slug):
    size, thick, col = ARC_SLOTS[slug]
    _cols = col if isinstance(col, (list, tuple)) else [col] * 4
    x0 = 225 - size // 2
    out = []
    for q in range(4):
        if slug == "active" and q == 1: continue  # 5 bulbs + 4 arcs = 9 slot elements > WFF XSD max 8 (validator-enforced); right arc omitted, large right bulb covers that rim
        _sw = {"concentric": [55, 55, 63, 63]}.get(slug, [60, 60, 60, 60])[q]
        start = q * 90 + (23 if (slug == "concentric" and q == 1) else 15); end = start + _sw; mid = start + _sw // 2
        sweep = end - start
        _ats = 24 if slug == "bold_utility" else 22 if slug == "modular" else 19 if slug == "concentric" else 19 if slug == "active" else 20
        _acol = "#FFE8C3A0" if slug == "concentric" else "#FFFFBDEA" if slug == "active" else "#FFFFFFFF"
        _r = (size - thick) / 2; _a0 = math.radians(start)
        _icon = (f'<PartImage x="{int(size/2 + _r * math.sin(_a0) - 12)}" y="{int(size/2 - _r * math.cos(_a0) - 12)}" width="24" height="24">'
                 f'<Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]"/></PartImage>')
        _cmid = (start + 12) if slug == "concentric" else (mid - 11) if slug == "modular" else mid
        ranged = (f'<PartDraw x="0" y="0" width="{size}" height="{size}">'
                  f'<Arc centerX="{size/2}" centerY="{size/2}" width="{size-thick}" height="{size-thick}" startAngle="{start}" endAngle="{end}"><Stroke color="#33FFFFFF" thickness="{thick}" cap="ROUND"/></Arc>'
                  f'<Arc centerX="{size/2}" centerY="{size/2}" width="{size-thick}" height="{size-thick}" startAngle="{start}" endAngle="{end}">'
                  f'<Transform target="endAngle" value="{start} + ([COMPLICATION.RANGED_VALUE_VALUE] - [COMPLICATION.RANGED_VALUE_MIN]) * {sweep} / clamp([COMPLICATION.RANGED_VALUE_MAX] - [COMPLICATION.RANGED_VALUE_MIN], 1, 1000000)"/>'
                  f'<Stroke color="{_cols[q]}" thickness="{thick}" cap="ROUND"/></Arc></PartDraw>'
                  + (f'<Group name="arcind{q}" x="0" y="0" width="{size}" height="{size}" pivotX="0.5" pivotY="0.5"><Transform target="angle" value="{start} + ([COMPLICATION.RANGED_VALUE_VALUE] - [COMPLICATION.RANGED_VALUE_MIN]) * {sweep} / clamp([COMPLICATION.RANGED_VALUE_MAX] - [COMPLICATION.RANGED_VALUE_MIN], 1, 1000000)"/>'
                     f'<PartDraw x="{size//2 - 7}" y="3" width="14" height="14"><Ellipse x="0" y="0" width="14" height="14"><Fill color="#FF000000"/></Ellipse><Ellipse x="2" y="2" width="10" height="10"><Fill color="{_cols[q]}"/></Ellipse></PartDraw></Group>')
                  + _arc_circ(size, _cmid, 30, _ats, _acol, "[COMPLICATION.TEXT]", flip_mid=mid))
        _track = (f'<PartDraw x="0" y="0" width="{size}" height="{size}">'
                  f'<Arc centerX="{size/2}" centerY="{size/2}" width="{size-thick}" height="{size-thick}" startAngle="{start}" endAngle="{end}"><Stroke color="#33FFFFFF" thickness="{thick}" cap="ROUND"/></Arc></PartDraw>')
        short = _track + _arc_circ(size, _cmid, 30, _ats, _acol, "[COMPLICATION.TEXT]", flip_mid=mid) + _icon
        long_ = _track + _arc_circ(size, _cmid, 30, _ats - 2, _acol, "[COMPLICATION.TITLE]", flip_mid=mid)
        _types = "RANGED_VALUE SHORT_TEXT GOAL_PROGRESS WEIGHTED_ELEMENTS" if slug == "concentric" else "RANGED_VALUE SHORT_TEXT LONG_TEXT GOAL_PROGRESS"
        _long = f'<Complication type="WEIGHTED_ELEMENTS">{ranged}</Complication>' if slug == "concentric" else f'<Complication type="LONG_TEXT">{long_}</Complication>'
        out.append(f'<ComplicationSlot slotId="arc{q}" x="{x0}" y="{x0}" width="{size}" height="{size}" supportedTypes="{_types}">'
                   f'<DefaultProviderPolicy defaultSystemProvider="EMPTY" defaultSystemProviderType="RANGED_VALUE"/>'
                   f'<BoundingArc centerX="{size/2}" centerY="{size/2}" width="{size}" height="{size}" thickness="{thick}" startAngle="{start}" endAngle="{end}"/>'
                   f'<Complication type="RANGED_VALUE">{ranged}</Complication><Complication type="SHORT_TEXT">{short}</Complication>{_long}<Complication type="GOAL_PROGRESS">{ranged}</Complication></ComplicationSlot>')
    return "".join(out)
def box_slot(slot_id, x, y, w, h, provider, color="#FFFFFFFF", bulb=None, icon_tint=None):
    global _CUR_BULB; _prev = _CUR_BULB; _CUR_BULB = bulb
    try: _types = comp_types(w, h, color, 22, icon_tint=icon_tint)
    finally: _CUR_BULB = _prev
    return (f'<ComplicationSlot slotId="{slot_id}" x="{x}" y="{y}" width="{w}" height="{h}" supportedTypes="{ALL_SLOT_TYPES}">'
            f'<DefaultProviderPolicy defaultSystemProvider="EMPTY" defaultSystemProviderType="SHORT_TEXT"/>'
            f'<BoundingBox x="0" y="0" width="{w}" height="{h}"/>'
            f'{_types}</ComplicationSlot>')
def arcs_arc_slot():
    # Perimeter arc complication (left rim), following the arc_slots()
    # precedent: BoundingArc is valid in the WFF v4 XSD (complication/
    # boundingElement.xsd) and Transform on Arc endAngle is proven there.
    start, end = 235, 305
    ranged = (f'<PartDraw x="0" y="0" width="430" height="430">'
              f'<Arc centerX="215" centerY="215" width="404" height="404" startAngle="{start}" endAngle="{end}"><Stroke color="#33FFFFFF" thickness="26" cap="ROUND"/></Arc>'
              f'<Arc centerX="215" centerY="215" width="404" height="404" startAngle="{start}" endAngle="{end}">'
              f'<Transform target="endAngle" value="{start} + ([COMPLICATION.RANGED_VALUE_VALUE] - [COMPLICATION.RANGED_VALUE_MIN]) * {end-start} / clamp([COMPLICATION.RANGED_VALUE_MAX] - [COMPLICATION.RANGED_VALUE_MIN], 1, 1000000)"/>'
              f'<Stroke color="#FFB0E8EC" thickness="26" cap="ROUND"/></Arc></PartDraw>'
              + _parttext(45, 198, 84, 34, 22, "#FFFFFFFF", "%s", ["[COMPLICATION.TEXT]"]))
    _track = (f'<PartDraw x="0" y="0" width="430" height="430">'
              f'<Arc centerX="215" centerY="215" width="404" height="404" startAngle="{start}" endAngle="{end}"><Stroke color="#33FFFFFF" thickness="26" cap="ROUND"/></Arc></PartDraw>')
    short = _track + _parttext(45, 198, 84, 34, 22, "#FFFFFFFF", "%s", ["[COMPLICATION.TEXT]"])
    return (f'<ComplicationSlot slotId="arcL" x="10" y="10" width="430" height="430" supportedTypes="RANGED_VALUE SHORT_TEXT LONG_TEXT">'
            f'<DefaultProviderPolicy defaultSystemProvider="EMPTY" defaultSystemProviderType="RANGED_VALUE"/>'
            f'<BoundingArc centerX="215" centerY="215" width="430" height="430" thickness="26" startAngle="{start}" endAngle="{end}"/>'
            f'<Complication type="RANGED_VALUE">{ranged}</Complication><Complication type="SHORT_TEXT">{short}</Complication><Complication type="LONG_TEXT">{short}</Complication></ComplicationSlot>')
def arcs_outer_slots():
    # Analog Arcs perimeter complications (stock: sunset top-left, UV
    # top-right, steps bottom-left, weather bottom-right), outside the
    # tick ring. BoundingArc + tangential PartText, XSD complication/
    # boundingElement.xsd and group/part/abstractPartType.xsd (angle).
    out = []
    for aid, mid, provider in [(0, 315, "EMPTY"), (1, 45, "EMPTY"), (2, 225, "EMPTY"), (3, 135, "EMPTY")]:
        start, end = mid - 28, mid + 28
        a = math.radians(mid - 90)
        tx = int(225 + 228 * math.cos(a) - 42); ty = int(225 + 228 * math.sin(a) - 17)
        txt = _parttext(tx, ty, 84, 34, 19, "#FFFFFFFF", "%s", ["[COMPLICATION.TEXT]"], angle=mid if mid <= 90 or mid >= 270 else mid - 180)
        track = (f'<PartDraw x="0" y="0" width="430" height="430"><Arc centerX="215" centerY="215" width="428" height="428" startAngle="{start}" endAngle="{end}"><Stroke color="#FF8FB4BC" thickness="6" cap="ROUND"/></Arc></PartDraw>')
        _prog = (f'<PartDraw x="0" y="0" width="430" height="430"><Arc centerX="215" centerY="215" width="428" height="428" startAngle="{start}" endAngle="{end}"><Stroke color="#FF8FB4BC" thickness="6" cap="ROUND"/></Arc>'
                 f'<Arc centerX="215" centerY="215" width="428" height="428" startAngle="{start}" endAngle="{end}"><Transform target="endAngle" value="{start} + ([COMPLICATION.RANGED_VALUE_VALUE] - [COMPLICATION.RANGED_VALUE_MIN]) * {end-start} / clamp([COMPLICATION.RANGED_VALUE_MAX] - [COMPLICATION.RANGED_VALUE_MIN], 1, 1000000)"/><Stroke color="#FFB0E8EC" thickness="6" cap="ROUND"/></Arc></PartDraw>')
        out.append(f'<ComplicationSlot slotId="arc{aid}" x="10" y="10" width="430" height="430" supportedTypes="SHORT_TEXT LONG_TEXT RANGED_VALUE GOAL_PROGRESS"><DefaultProviderPolicy defaultSystemProvider="{provider}" defaultSystemProviderType="SHORT_TEXT"/><BoundingArc centerX="215" centerY="215" width="430" height="430" thickness="30" startAngle="{start}" endAngle="{end}"/><Complication type="SHORT_TEXT">{track}{txt}</Complication><Complication type="LONG_TEXT">{track}{txt}</Complication><Complication type="RANGED_VALUE">{_prog}{txt}</Complication><Complication type="GOAL_PROGRESS">{_prog}{txt}</Complication></ComplicationSlot>')
    return "".join(out)
def quad_arc_slots(prefix, text_color="#FFFFFFFF"):
    # Stock quadrant ComplicationArcs (Koru widgets: start 15, sweep 60
    # per quadrant, arc-width 10-16, textArc font 24): four BoundingArc
    # slots centred on the quadrant mids, EMPTY by default.
    out = []
    for q, mid in enumerate((45, 135, 225, 315)):
        a0, a1 = mid - 30, mid + 30
        circ = (f'<PartText x="0" y="0" width="450" height="450"><TextCircular centerX="225" centerY="225" width="388" height="388" startAngle="{a0}" endAngle="{a1}" direction="CLOCKWISE" align="CENTER">'
                f'<Font family="facefont" size="24" weight="BOLD" color="{text_color}"><Template><![CDATA[%s]]><Parameter expression="[COMPLICATION.TEXT]"/></Template></Font></TextCircular></PartText>')
        _track = (f'<PartDraw x="18" y="18" width="414" height="414"><Arc centerX="207" centerY="207" width="404" height="404" startAngle="{a0}" endAngle="{a1}"><Stroke color="#33FFFFFF" thickness="10" cap="ROUND"/></Arc></PartDraw>')
        circ = _track + circ
        ranged = (f'<PartDraw x="18" y="18" width="414" height="414"><Arc centerX="207" centerY="207" width="404" height="404" startAngle="{a0}" endAngle="{a1}"><Stroke color="#33FFFFFF" thickness="10" cap="ROUND"/></Arc>'
                  f'<Arc centerX="207" centerY="207" width="404" height="404" startAngle="{a0}" endAngle="{a1}"><Transform target="endAngle" value="{a0} + ([COMPLICATION.RANGED_VALUE_VALUE] - [COMPLICATION.RANGED_VALUE_MIN]) * 60 / clamp([COMPLICATION.RANGED_VALUE_MAX] - [COMPLICATION.RANGED_VALUE_MIN], 1, 1000000)"/><Stroke color="{text_color}" thickness="10" cap="ROUND"/></Arc></PartDraw>' + circ)
        out.append(f'<ComplicationSlot slotId="{prefix}{q}" x="0" y="0" width="450" height="450" supportedTypes="SHORT_TEXT LONG_TEXT RANGED_VALUE">'
                   f'<DefaultProviderPolicy defaultSystemProvider="EMPTY" defaultSystemProviderType="SHORT_TEXT"/>'
                   f'<BoundingArc centerX="225" centerY="225" width="414" height="414" thickness="10" startAngle="{a0}" endAngle="{a1}"/>'
                   f'<Complication type="SHORT_TEXT">{circ}</Complication><Complication type="LONG_TEXT">{circ}</Complication><Complication type="RANGED_VALUE">{ranged}</Complication></ComplicationSlot>')
    return "".join(out)
def concentric_rings():
    # Upright numerals on rotating rings: a Group rotating with the
    # time (Transform on Group, groupElement.xsd) carries PartTexts
    # whose own Transform counter-rotates (AbstractPartType allows
    # Transform + pivot), so digits travel but stay upright, as stock.
    out = []
    for gname, expr, radius, size, col in [("secRing", "[SECOND] * 6", 210, 23, "#FFD2CDC3"), ("minRing", "[MINUTE] * 6 + [SECOND] / 10", 114, 23, "#FFD8D2C8")]:
        parts = []
        for h in range(12):
            val = h * 5
            # concentric20 digits increase counter-clockwise from east
            # (SweepSecondHand digits-00 east, -05 NE...): clockwise
            # angle from top = 90 - val*6.
            a = math.radians(90 - val * 6)
            cx = 225 + radius * math.sin(a); cy = 225 - radius * math.cos(a)
            parts.append(f'<PartText x="{int(cx - 22)}" y="{int(cy - 14)}" width="44" height="28" pivotX="0.5" pivotY="0.5"><Variant mode="AMBIENT" target="alpha" value="150"/><Transform target="angle" value="0 - ({expr})"/><Text align="CENTER"><Font family="facefont" size="{size}" weight="BOLD" color="{col}">{val:02d}</Font></Text></PartText>')
        out.append(f'<Group id="{gname}" name="{gname}" x="0" y="0" width="450" height="450" pivotX="0.5" pivotY="0.5"><Transform target="angle" value="{expr}"/>{"".join(parts)}</Group>')
    return "".join(out)
def rotation_text():
    # Dynamic text ON the hands (jru builders: hour jse case2 x20 y76,
    # minute jsd case5 x12 y94 on the 192 grid; paints size16 ->
    # 37.5px, HandTextAnimationElement: date MMMd on hour, weekday
    # EEEE on minute). A Group rotating with the hand angle carries a
    # PartText laid along the hand (angle 270). Stock flip/scale
    # animation (jrt 0.42/0.17 interpolators) has no WFF equivalent.
    hour = ('<Group id="hourHandText" name="hourHandText" x="0" y="0" width="450" height="450" pivotX="0.5" pivotY="0.5"><Variant mode="AMBIENT" target="alpha" value="0"/><Transform target="angle" value="[HOUR_ANGLE]"/>'
            '<PartText x="150" y="142" width="150" height="36" pivotX="0.5" pivotY="0.5" angle="270"><Text align="CENTER">'
            '<Font family="facefont" size="21" weight="BOLD" color="#FF14141E"><Template><![CDATA[%s %s]]><Parameter expression="[MONTH_S]"/><Parameter expression="[DAY]"/></Template></Font></Text></PartText></Group>')
    minute = ('<Group id="minuteHandText" name="minuteHandText" x="0" y="0" width="450" height="450" pivotX="0.5" pivotY="0.5"><Variant mode="AMBIENT" target="alpha" value="0"/><Transform target="angle" value="[MINUTE_ANGLE]"/>'
              '<PartText x="120" y="112" width="210" height="36" pivotX="0.5" pivotY="0.5" angle="270"><Text align="CENTER">'
              '<Font family="facefont" size="21" weight="BOLD" color="#FFFFFFFF"><Upper><Template><![CDATA[%s]]><Parameter expression="[DAY_OF_WEEK_F]"/></Template></Upper></Font></Text></PartText></Group>')
    # Second-hand tail rect (jrz case2: 22x8 at q-22 -> 52x19 tail) and
    # centre circles (jrz case3/5: outside circle r8 in the second
    # colour -> salmon d38, inner circle r3 -> black d14).
    sectail = ('<Group id="secTail" name="secTail" x="0" y="0" width="450" height="450" pivotX="0.5" pivotY="0.5"><Variant mode="AMBIENT" target="alpha" value="0"/><Transform target="angle" value="[SECOND] * 6"/>'
               '<PartDraw x="216" y="225" width="19" height="52"><Rectangle x="0" y="0" width="19" height="52"><Fill color="#FFFD7272"/></Rectangle></PartDraw></Group>')
    centre = ('<PartDraw x="206" y="206" width="38" height="38"><Ellipse x="0" y="0" width="38" height="38"><Fill color="#FFFD7272"/></Ellipse><Ellipse x="12" y="12" width="14" height="14"><Fill color="#FF000000"/></Ellipse></PartDraw>')
    return hour + minute + sectail + centre
def rotation_index_disc():
    # Indices Lottie (res/Bg.json, jsd case12): a colour-b disc (d71,
    # r186) steps around the hour indices once a minute (5s per
    # index, jrz case6 seconds progress), carrying the index number
    # (black, bold, upright) it currently covers: at [SECOND]=36 the
    # disc is on index 7, as in the stock preview.
    _step = "floor([SECOND] / 5) * 30"
    _num = "floor((([SECOND] + 55) % 60) / 5) + 1"
    return (f'<Group id="indexDisc" name="indexDisc" x="0" y="0" width="450" height="450" pivotX="0.5" pivotY="0.5"><Variant mode="AMBIENT" target="alpha" value="0"/><Transform target="angle" value="{_step}"/>'
            '<PartDraw x="190" y="5" width="70" height="70"><Ellipse x="0" y="0" width="70" height="70"><Fill color="#FF323AFF"/></Ellipse></PartDraw>'
            f'<PartText x="190" y="15" width="70" height="50" pivotX="0.5" pivotY="0.5"><Transform target="angle" value="0 - ({_step})"/><Text align="CENTER">'
            f'<Font family="facefont" size="50" weight="BOLD" color="#FF000000"><Template><![CDATA[%d]]><Parameter expression="{_num}"/></Template></Font></Text></PartText></Group>')
def subdial_hand(cx, cy, expr):
    # Live subdial needle (Koru hand_subdial 12x66): PartImage supports
    # Transform/Variant/pivot per AbstractPartType in the v4 XSD.
    # Needle reaches ~46px from the pin: stock subdial needles stop
    # well inside the 60px-radius subdial rim, not at its edge.
    return (f'<PartImage x="{cx - 3}" y="{cy - 56}" width="6" height="62" pivotX="0.5" pivotY="{56/62:.5f}"><Variant mode="AMBIENT" target="alpha" value="160"/>'
            f'<Transform target="angle" value="{expr}"/><Image resource="subdial_hand"/></PartImage>')
def subdial_hand_png():
    from PIL import Image, ImageDraw
    img = Image.new("RGBA", (36, 198), (0, 0, 0, 0)); d = ImageDraw.Draw(img)
    d.rounded_rectangle([6, 6, 30, 192], radius=9, fill=(200, 230, 80, 255))
    return _png_bytes(img.resize((6, 62)))
def sec_ring_png():
    from PIL import Image, ImageDraw
    img = Image.new("RGBA", (120, 120), (0, 0, 0, 0)); d = ImageDraw.Draw(img)
    for m in range(60):
        a = math.radians(m * 6 - 90); r0, r1 = (50, 58) if m % 5 == 0 else (54, 58)
        d.line([60 + r0 * math.cos(a), 60 + r0 * math.sin(a), 60 + r1 * math.cos(a), 60 + r1 * math.sin(a)], fill=(197, 202, 233, 255), width=2)
    return _png_bytes(img)
def bulb_ticks_png():
    # Corsa right-bulb dashed tick ring: 24 dashes + top value dot,
    # drawn in the 101px bulb box (stock texture, see static preview).
    from PIL import Image, ImageDraw
    img = Image.new("RGBA", (101, 101), (0, 0, 0, 0)); d = ImageDraw.Draw(img)
    for m in range(24):
        a = math.radians(m * 15 - 90)
        d.line([50.5 + 44 * math.cos(a), 50.5 + 44 * math.sin(a), 50.5 + 49 * math.cos(a), 50.5 + 49 * math.sin(a)], fill=(125,130,145,255), width=2)
    d.ellipse([46, 1, 55, 9], fill=(196,181,235,255))
    return _png_bytes(img)
def hour_disc_png():
    # Corsa hours-ring-hand disc (130px @480 -> 122px): 12 tick
    # rects (6x14 at r65, digital_clock.defs HipowerLopowerTick
    # groups) on a transparent disc; the current hour value is the
    # separate live centre text, not ring numerals.
    from PIL import Image, ImageDraw
    img = Image.new("RGBA", (122, 122), (0, 0, 0, 0)); d = ImageDraw.Draw(img)
    for h in range(12):
        a = math.radians(h * 30 - 90)
        d.line([61 + 48 * math.cos(a), 61 + 48 * math.sin(a), 61 + 58 * math.cos(a), 61 + 58 * math.sin(a)], fill=(148,158,175,255), width=4)
    return _png_bytes(img)
def sec_bezel_png():
    # Corsa SweepSecondHand bezel: numerals travel with the second
    # hand but stay upright (stock preview), so each asset digit is
    # pre-rotated by +216deg: the face-level Transform (-[SECOND]*6,
    # -216 at 10:09:36) then lands it upright at its final position
    # (final angle from north = 282-6s, measured on the stock preview).
    from PIL import Image, ImageDraw
    img = Image.new("RGBA", (450, 450), (0, 0, 0, 0)); d = ImageDraw.Draw(img)
    for s in range(0, 60, 2):
        _fin = 282 - s * 6
        _asset = _fin + 216
        _a = math.radians(_asset); x, y = 225 + 214 * math.sin(_a), 225 - 214 * math.cos(_a)
        _tile = Image.new("RGBA", (64, 40), (0,0,0,0)); _td = ImageDraw.Draw(_tile)
        _center_text(_td, (32, 20), f"{s:02d}", _font(19), (122, 131, 141, 255))
        _tile = _tile.rotate(144, resample=Image.BICUBIC, expand=True)
        d._image.paste(_tile, (int(x - _tile.width/2), int(y - _tile.height/2)), _tile)
    return _png_bytes(img)
# Traced BananaFonts goo centre-lines (unit box, x right / y down).
# 0,1,9 traced from the colorform stock preview and 0,4,2,8 from the
# create stock preview (the only digits those previews show); 3,5,6,7
# are constructed in the same blobby style (no bananafonts CSS/defs
# for them ship in the repo). Each entry is a list of subpaths; a
# subpath is (points, closed). Rendering draws a thick rounded tube
# along the smoothed (Catmull-Rom) centre-line, so the digit is the
# stock solid goo blob, not a hollow font-glyph ring.
GOO_PATHS = {
 0: [([(0.52,0.05),(0.70,0.07),(0.84,0.17),(0.91,0.34),(0.89,0.55),(0.81,0.74),(0.66,0.89),(0.48,0.95),(0.31,0.91),(0.17,0.79),(0.09,0.60),(0.10,0.39),(0.19,0.21),(0.34,0.09)], True)],
 1: [([(0.16,0.66),(0.27,0.44),(0.41,0.22),(0.57,0.06),(0.71,0.08),(0.75,0.26),(0.72,0.50),(0.70,0.72),(0.72,0.93)], False)],
 2: [([(0.20,0.32),(0.28,0.16),(0.48,0.06),(0.68,0.08),(0.82,0.22),(0.80,0.39),(0.64,0.55),(0.42,0.71),(0.22,0.86),(0.20,0.93),(0.44,0.95),(0.76,0.93)], False)],
 3: [([(0.24,0.18),(0.38,0.07),(0.60,0.06),(0.78,0.16),(0.80,0.31),(0.66,0.44),(0.50,0.49),(0.68,0.55),(0.81,0.68),(0.76,0.84),(0.58,0.94),(0.36,0.93),(0.22,0.83)], False)],
 4: [([(0.66,0.07),(0.52,0.28),(0.34,0.50),(0.18,0.66),(0.14,0.68)], False),
     ([(0.12,0.67),(0.88,0.64)], False),
     ([(0.66,0.07),(0.69,0.38),(0.71,0.68),(0.72,0.94)], False)],
 5: [([(0.76,0.07),(0.40,0.07),(0.31,0.32),(0.46,0.45),(0.68,0.51),(0.81,0.65),(0.77,0.81),(0.60,0.92),(0.38,0.94),(0.22,0.86)], False)],
 6: [([(0.60,0.06),(0.42,0.14),(0.28,0.32),(0.20,0.55),(0.22,0.72)], False),
     ([(0.52,0.52),(0.70,0.56),(0.82,0.69),(0.80,0.83),(0.64,0.93),(0.42,0.94),(0.25,0.85),(0.21,0.70),(0.32,0.57),(0.52,0.52)], True)],
 7: [([(0.14,0.09),(0.86,0.07),(0.74,0.30),(0.56,0.58),(0.40,0.86),(0.34,0.95)], False)],
 8: [([(0.50,0.06),(0.66,0.08),(0.77,0.20),(0.74,0.34),(0.58,0.44),(0.42,0.36),(0.34,0.22),(0.38,0.10),(0.50,0.06)], True),
     ([(0.50,0.44),(0.68,0.48),(0.82,0.62),(0.80,0.78),(0.64,0.91),(0.44,0.94),(0.27,0.85),(0.22,0.66),(0.32,0.52),(0.50,0.44)], True)],
 9: [([(0.40,0.40),(0.24,0.36),(0.16,0.24),(0.22,0.12),(0.38,0.05),(0.60,0.04),(0.79,0.11),(0.89,0.27),(0.87,0.47),(0.77,0.64),(0.60,0.79),(0.40,0.90),(0.24,0.95)], False)],
}
GOO_TUBE_W = {0:0.20, 1:0.20, 2:0.20, 3:0.20, 4:0.20, 5:0.20, 6:0.20, 7:0.20, 8:0.20, 9:0.20}
GOO_BOX = {}  # per-digit boxes; empty = default (0.02,0.02,0.92,0.98) in digit_bitmap (was undefined: colorform regen crashed)
HAND_SHADOW = {}  # slugs with a stock hand-shadow layer in preview; empty = none (was undefined: analog preview regen crashed)
K1_BG_ANNULUS = {}  # K1 traced annulus slugs; empty = none (was undefined: bg regen crashed)
def _k1_mosaic(slug):
    raise RuntimeError("K1 mosaic unavailable for "+slug)
def _goo_alpha(v, W, H, tube_w=None, box=(0.03,0.02,0.97,0.98)):
    # Alpha mask of digit v as thick rounded tubes along GOO_PATHS.
    from PIL import Image, ImageDraw
    SS = 3
    img = Image.new("L", (W*SS, H*SS), 0); dr = ImageDraw.Draw(img)
    tw = (tube_w if tube_w is not None else GOO_TUBE_W[int(v)] * W) * SS
    x0, y0, x1, y1 = box
    def _map(p): return ((x0 + p[0]*(x1-x0)) * W * SS, (y0 + p[1]*(y1-y0)) * H * SS)
    def _smooth(pts, closed):
        # Catmull-Rom through pts, ~10 samples per segment.
        P = pts
        if closed: ext = [P[-2], P[-1]] + P + [P[0], P[1]]
        else: ext = [P[0]] + P + [P[-1]]
        out = []
        for i in range(len(ext)-3):
            p0,p1,p2,p3 = ext[i],ext[i+1],ext[i+2],ext[i+3]
            for s in range(10):
                t = s/10.0; t2,t3 = t*t,t*t*t
                out.append(tuple(0.5*((2*p1[k]) + (-p0[k]+p2[k])*t + (2*p0[k]-5*p1[k]+4*p2[k]-p3[k])*t2 + (-p0[k]+3*p1[k]-3*p2[k]+p3[k])*t3) for k in range(2)))
        out.append(P[0] if closed else P[-1])
        return out
    for pts, closed in GOO_PATHS[int(v)]:
        sm = [_map(p) for p in _smooth(pts, closed)]
        if closed: sm.append(sm[0])
        # Stamp discs along the centre-line (PIL wide polylines spike
        # at dense Catmull-Rom joints); spacing << radius gives a
        # smooth thick tube with round caps/joins.
        r = tw/2; out = []
        for i in range(len(sm)-1):
            (ax,ay),(bx,by) = sm[i], sm[i+1]
            n = max(1, int(max(abs(bx-ax), abs(by-ay)) / max(r*0.35, 1.0)))
            for s in range(n): out.append((ax+(bx-ax)*s/n, ay+(by-ay)*s/n))
        out.append(sm[-1])
        for cx,cy in out:
            dr.ellipse([cx-r,cy-r,cx+r,cy+r], fill=255)
    return img.resize((W, H), Image.LANCZOS)
GOO_TUBE_W = {0:0.20, 1:0.20, 2:0.20, 3:0.20, 4:0.20, 5:0.20, 6:0.20, 7:0.20, 8:0.20, 9:0.20}
def _pos_transform(tile, angle=0, scale=1.0, shear=0.0):
    from PIL import Image
    if scale != 1.0:
        tile = tile.resize((max(1,int(tile.width*scale)), max(1,int(tile.height*scale))), Image.BICUBIC)
    if shear:
        w, h = tile.size
        tile = tile.transform((w, h), Image.AFFINE, (1, shear, -shear*h/2, 0, 1, 0), resample=Image.BICUBIC)
    if angle:
        tile = tile.rotate(angle, resample=Image.BICUBIC, expand=False)
    return tile
CF_POS_TRANSFORM = [(-9, 0.92, -0.05), (-15, 1.0, 0.05), (8, 0.93, 0.24), (8, 0.95, 0.10)]  # TL angle -9 measured better (E1 sweep)
CF_POSITIONS = [(34,94),(171,35),(144,248),(285,183)]
CF_DROPS = True
CF_ROW_LEAN = [(-15, -0.05), (8, 0.15)]
CF_STOPS = [(0.0,(248,92,52)),(0.14,(248,158,52)),(0.28,(240,205,64)),(0.42,(190,222,84)),(0.56,(120,214,150)),(0.70,(110,202,228)),(0.84,(148,172,240)),(1.0,(182,158,228))]
GOO_BOX = {}  # per-digit boxes; empty = default (0.02,0.02,0.92,0.98) in digit_bitmap (was undefined: colorform regen crashed)
HAND_SHADOW = {}  # slugs with a stock hand-shadow layer in preview; empty = none (was undefined: analog preview regen crashed)
K1_BG_ANNULUS = {}  # K1 traced annulus slugs; empty = none (was undefined: bg regen crashed)
def _k1_mosaic(slug):
    raise RuntimeError("K1 mosaic unavailable for "+slug)

def sparkle_png():
    # Own white four-point sparkle (stock Colorform/Create sparkle art).
    from PIL import Image, ImageDraw
    img = Image.new("RGBA", (60, 60), (0,0,0,0)); d = ImageDraw.Draw(img)
    d.polygon([(30,2),(38,22),(58,30),(38,38),(30,58),(22,38),(2,30),(22,22)], fill=(255,255,255,255))
    return _png_bytes(img)
CF_TRACED = {'tiles': {'t1': {'ox': 36, 'oy': 103, 'polys': [{'hole': False, 'pts': [[0.0596, 0.7086], [0.0, 0.7349], [0.0, 0.8924], [0.0596, 0.9186], [0.1192, 0.9186], [0.1921, 0.8766], [0.2119, 0.7926], [0.1656, 0.7296]]}, {'hole': False, 'pts': [[0.8411, 0.6614], [0.8213, 0.7086], [0.755, 0.7454], [0.755, 0.7611], [0.8213, 0.7979], [0.8345, 0.8399], [0.8544, 0.8451], [0.8742, 0.7821], [0.9405, 0.7244], [0.8809, 0.7086], [0.861, 0.6614]]}, {'hole': False, 'pts': [[0.9868, 0.0892], [0.9471, 0.1312], [0.9074, 0.2467], [0.914, 0.4042], [0.9868, 0.5249]]}, {'hole': False, 'pts': [[0.6822, 0.0], [0.5431, 0.0157], [0.3709, 0.105], [0.1126, 0.3097], [0.0132, 0.4357], [0.0132, 0.5144], [0.0662, 0.5722], [0.1656, 0.5827], [0.2119, 0.5669], [0.2914, 0.4934], [0.3908, 0.3149], [0.4769, 0.21], [0.5563, 0.168], [0.6159, 0.189], [0.6093, 0.273], [0.4305, 0.5774], [0.3378, 0.7926], [0.351, 0.8766], [0.3908, 0.9186], [0.4437, 0.9396], [0.5034, 0.9448], [0.5961, 0.9239], [0.6491, 0.8766], [0.6822, 0.8031], [0.7087, 0.4829], [0.8146, 0.1732], [0.7948, 0.063], [0.755, 0.0262]]}], 'gloss': [[[0.1391, 0.7506], [0.1126, 0.7349], [0.0662, 0.7349], [0.0199, 0.7611], [0.0132, 0.7874], [0.0397, 0.8031], [0.106, 0.7979], [0.1391, 0.7769]], [[0.8544, 0.6666], [0.8279, 0.7139], [0.755, 0.7506], [0.8279, 0.7926], [0.8478, 0.8451], [0.8742, 0.7716], [0.9339, 0.7349], [0.8676, 0.7034]], [[0.5365, 0.5669], [0.4901, 0.5932], [0.457, 0.6351], [0.404, 0.7454], [0.3974, 0.8399], [0.4504, 0.8766], [0.4901, 0.8714], [0.5365, 0.8084], [0.5563, 0.5879]], [[0.2583, 0.2782], [0.2053, 0.2887], [0.1192, 0.3569], [0.0729, 0.4357], [0.0795, 0.4934], [0.1457, 0.4882], [0.2318, 0.4147], [0.2715, 0.3412], [0.2715, 0.2887]], [[0.6226, 0.0472], [0.6292, 0.0735], [0.6557, 0.0892], [0.7087, 0.0945], [0.7352, 0.0787], [0.7285, 0.0525], [0.702, 0.0315], [0.6623, 0.0262]]]}, 't0': {'ox': 171, 'oy': 27, 'polys': [{'hole': False, 'pts': [[0.9868, 0.9029], [0.9007, 0.9921], [0.9868, 0.9921]]}, {'hole': False, 'pts': [[0.1258, 0.0945], [0.0861, 0.1627], [0.0199, 0.1995], [0.0861, 0.2467], [0.1126, 0.3149], [0.1523, 0.2257], [0.2119, 0.1837], [0.1391, 0.1417]]}, {'hole': False, 'pts': [[0.8742, 0.0367], [0.7484, 0.0052], [0.5232, 0.0262], [0.3709, 0.0945], [0.2252, 0.2362], [0.159, 0.3569], [0.1457, 0.4619], [0.0596, 0.5092], [0.0, 0.6509], [0.0, 0.7769], [0.0265, 0.8609], [0.0662, 0.9186], [0.159, 0.9868], [0.5497, 0.9921], [0.6954, 0.9239], [0.808, 0.8346], [0.8941, 0.7349], [0.9868, 0.5669], [0.9868, 0.1312]]}, {'hole': True, 'pts': [[0.7285, 0.2047], [0.7815, 0.2415], [0.8146, 0.294], [0.8213, 0.4147], [0.7219, 0.6509], [0.6491, 0.7349], [0.5365, 0.8136], [0.4371, 0.8451], [0.3047, 0.8294], [0.2186, 0.7454], [0.2186, 0.5827], [0.3113, 0.5932], [0.3974, 0.5459], [0.4371, 0.4777], [0.4636, 0.3307], [0.5563, 0.2257], [0.6491, 0.1942]]}], 'gloss': [[[0.5895, 0.8451], [0.563, 0.8346], [0.4636, 0.8609], [0.404, 0.8924], [0.404, 0.9134], [0.4371, 0.9291], [0.51, 0.9239], [0.5828, 0.8819]], [[0.9471, 0.1942], [0.9339, 0.2047], [0.9405, 0.2572], [0.9802, 0.2677], [0.9868, 0.2047]], [[0.3775, 0.1732], [0.3378, 0.1837], [0.2782, 0.231], [0.2119, 0.3517], [0.2119, 0.4672], [0.2252, 0.4934], [0.2715, 0.5249], [0.298, 0.5197], [0.3245, 0.4829], [0.3245, 0.2992]], [[0.1192, 0.0997], [0.0927, 0.1627], [0.0265, 0.2047], [0.0927, 0.2467], [0.1192, 0.3097], [0.1391, 0.231], [0.2053, 0.1785], [0.1656, 0.168], [0.1325, 0.1417]], [[0.7087, 0.042], [0.702, 0.0525], [0.7219, 0.0735], [0.9074, 0.1732], [0.9405, 0.168], [0.9471, 0.147], [0.9272, 0.105], [0.8676, 0.0577], [0.7749, 0.0315]]]}, 'b0': {'ox': 146, 'oy': 248, 'polys': [{'hole': False, 'pts': [[0.9868, 0.6719], [0.9471, 0.6876], [0.9074, 0.7349], [0.9074, 0.7821], [0.9736, 0.8399]]}, {'hole': False, 'pts': [[0.702, 0.0157], [0.5232, 0.0105], [0.3378, 0.084], [0.2119, 0.2047], [0.1656, 0.3464], [0.0596, 0.4514], [0.0066, 0.5984], [0.0132, 0.7454], [0.0729, 0.8556], [0.2119, 0.9396], [0.3775, 0.9501], [0.5365, 0.8976], [0.702, 0.7664], [0.8146, 0.5984], [0.8809, 0.4147], [0.8875, 0.1942], [0.8213, 0.084]]}, {'hole': True, 'pts': [[0.6292, 0.1575], [0.6822, 0.189], [0.7153, 0.2467], [0.7087, 0.3832], [0.6491, 0.5354], [0.5895, 0.6089], [0.4901, 0.6824], [0.404, 0.7086], [0.3047, 0.7034], [0.2318, 0.6561], [0.1987, 0.5669], [0.2782, 0.5722], [0.3576, 0.5302], [0.3841, 0.4672], [0.3841, 0.294], [0.4371, 0.21], [0.5232, 0.1575]]}], 'gloss': [[[0.5431, 0.7034], [0.5298, 0.6981], [0.4437, 0.7349], [0.3841, 0.7454], [0.298, 0.7349], [0.2649, 0.7611], [0.2715, 0.7874], [0.3378, 0.8136], [0.4305, 0.8031], [0.5298, 0.7401]], [[0.2517, 0.4462], [0.2186, 0.4777], [0.2186, 0.5039], [0.2384, 0.5249], [0.2782, 0.5302], [0.3047, 0.5039], [0.3047, 0.4777], [0.2782, 0.4514]], [[0.3312, 0.1732], [0.3047, 0.1732], [0.2649, 0.1995], [0.2119, 0.2782], [0.1987, 0.3779], [0.2318, 0.4304], [0.2715, 0.4199], [0.2914, 0.3884], [0.2914, 0.2835], [0.3378, 0.1942]], [[0.0596, 0.0], [0.0927, 0.021], [0.1126, 0.0735], [0.1391, 0.0]]]}, 'b9': {'ox': 293, 'oy': 175, 'polys': [{'hole': False, 'pts': [[0.6358, 0.021], [0.4371, 0.0052], [0.3245, 0.0315], [0.2119, 0.084], [0.1258, 0.1522], [0.0662, 0.231], [0.0331, 0.3202], [0.0397, 0.4409], [0.1192, 0.5407], [0.2252, 0.5774], [0.3643, 0.5774], [0.4835, 0.5354], [0.5828, 0.4619], [0.6159, 0.3989], [0.6027, 0.3254], [0.5431, 0.2992], [0.4967, 0.3045], [0.351, 0.3727], [0.2782, 0.3622], [0.2451, 0.2887], [0.2715, 0.2362], [0.3179, 0.1995], [0.4371, 0.1627], [0.5232, 0.1732], [0.6159, 0.231], [0.6623, 0.3254], [0.6491, 0.4357], [0.563, 0.5669], [0.404, 0.6771], [0.1126, 0.7769], [0.0199, 0.8451], [0.0132, 0.9239], [0.106, 0.9921], [0.3047, 0.9868], [0.4636, 0.9239], [0.6159, 0.8136], [0.6491, 0.8504], [0.6756, 0.7664], [0.7352, 0.7244], [0.7153, 0.6981], [0.7815, 0.6037], [0.8411, 0.4567], [0.8544, 0.294], [0.8213, 0.1837], [0.7749, 0.1102], [0.7153, 0.0577]]}], 'gloss': [[[0.4371, 0.7296], [0.3974, 0.7244], [0.1258, 0.8084], [0.0861, 0.8346], [0.0861, 0.8766], [0.1523, 0.8976], [0.2848, 0.8661], [0.3974, 0.7979], [0.4371, 0.7506]], [[0.6424, 0.6456], [0.6093, 0.7139], [0.5497, 0.7454], [0.6159, 0.7874], [0.6424, 0.8504], [0.6689, 0.7664], [0.7219, 0.7296], [0.7219, 0.7191], [0.6623, 0.6929]], [[0.5696, 0.3359], [0.51, 0.3307], [0.4437, 0.3569], [0.3974, 0.4042], [0.404, 0.4252], [0.4636, 0.4357], [0.5232, 0.4147], [0.5762, 0.3622]], [[0.6954, 0.0997], [0.6689, 0.1155], [0.6623, 0.1417], [0.6822, 0.1627], [0.7087, 0.168], [0.7352, 0.1522], [0.7352, 0.1207]], [[0.3245, 0.0787], [0.3312, 0.0945], [0.4967, 0.0892], [0.5762, 0.1102], [0.6292, 0.1102], [0.6491, 0.0892], [0.6491, 0.0682], [0.6226, 0.0472], [0.5563, 0.0315], [0.4173, 0.0367]]]}}, 'drops': [{'polys': [[[375.0, 83.9], [360.2, 83.9], [349.3, 89.8], [335.5, 110.5], [332.6, 140.1], [339.5, 156.9], [347.4, 162.8], [353.3, 162.8], [356.2, 158.9], [359.2, 134.2], [366.1, 127.3], [382.9, 119.4], [388.8, 111.5], [388.8, 96.7]]], 'gloss': [[[374.0, 91.8], [369.1, 87.8], [359.2, 88.8], [351.3, 94.7], [349.3, 103.6], [354.3, 107.6], [364.1, 105.6], [371.1, 100.7]]]}, {'polys': [[[390.8, 122.4], [379.9, 131.2], [378.0, 144.1], [383.9, 152.0], [397.7, 153.9], [406.6, 149.0], [411.5, 136.2], [404.6, 124.3]]], 'gloss': [[[389.8, 127.3], [387.8, 131.2], [389.8, 135.2], [394.7, 136.2], [398.7, 134.2], [399.7, 128.3], [397.7, 126.3]]]}, {'polys': [[[44.4, 235.9], [31.6, 245.7], [29.6, 260.5], [39.5, 273.4], [53.3, 275.3], [64.1, 267.4], [67.1, 251.6], [60.2, 239.8]]], 'gloss': [[[56.2, 243.7], [52.3, 240.8], [45.4, 240.8], [38.5, 245.7], [37.5, 250.7], [41.4, 253.6], [51.3, 252.6], [56.2, 248.7]]]}, {'polys': [[[96.7, 297.0], [68.1, 307.9], [57.2, 317.8], [54.3, 328.6], [57.2, 329.6], [79.9, 318.8], [95.7, 320.7], [99.7, 325.7], [99.7, 333.6], [84.9, 352.3], [82.9, 362.2], [91.8, 375.0], [107.6, 378.9], [119.4, 373.0], [127.3, 363.2], [135.2, 342.4], [136.2, 324.7], [131.2, 309.9], [123.4, 302.0], [110.5, 297.0]]], 'gloss': [[[127.3, 329.6], [120.4, 329.6], [117.4, 332.6], [116.4, 339.5], [119.4, 342.4], [123.4, 343.4], [129.3, 339.5], [130.3, 333.6]], [[89.8, 304.9], [104.6, 311.8], [117.4, 324.7], [124.3, 322.7], [126.3, 319.7], [124.3, 310.9], [113.5, 303.0], [97.7, 301.0]]]}, {'polys': [[[280.3, 394.7], [290.1, 405.6], [310.9, 407.6], [335.5, 395.7], [341.4, 389.8], [342.4, 382.9], [317.8, 381.9], [301.0, 374.0], [292.1, 374.0], [283.2, 379.9]]], 'gloss': [[[288.2, 380.9], [288.2, 384.9], [295.1, 388.8], [302.0, 388.8], [307.9, 384.9], [302.0, 378.0], [292.1, 378.0]]]}]}  # traced goo outlines (tile fractions / global 450 drops) from the stock preview
GOO_GLOSS = {
 (0, 0): [(0.274, 0.36, 0.05, 0.13), (0.83, 0.09, 0.09, 0.05), (0.496, 0.881, 0.07, 0.03)],
 (0, 1): [(0.476, 0.731, 0.06, 0.11), (0.166, 0.385, 0.07, 0.08), (0.672, 0.057, 0.04, 0.025)],
 (1, 0): [(0.249, 0.30, 0.045, 0.10), (0.386, 0.76, 0.11, 0.035)],
 (1, 9): [(0.245, 0.812, 0.13, 0.06), (0.495, 0.064, 0.12, 0.025), (0.477, 0.379, 0.06, 0.04), (0.629, 0.738, 0.05, 0.05)],
}  # traced gloss blobs (tile fractions: cx, cy, rx, ry) from the stock-preview digits 10:09
def digit_bitmap(v, row=0, lean=False):
    # Colourform stock digits are glossy rainbow blobs; a WFF Font is
    # single-colour, so the digits ship as own PIL bitmaps selected
    # by digit Condition.
    # Stock tile facts (bananafonts/symbols/digital_clock.defs): digit
    # images are 159x200 @480 (149x188 @450 here); no digit bitmap
    # files ship in the stock asset dump, so the tiles are synthesized.
    # The mask is the traced goo tube (GOO_PATHS above); the fill is
    # the measured stock rainbow profile with a slight per-column
    # hue advance (top red/orange to bottom blue/purple).
    from PIL import Image, ImageDraw
    Wd, Hd = 149, 188  # Banana digit image 159x200 @480 -> 450 (bananafonts/symbols/digital_clock.defs)
    # Traced goo tube (see GOO_PATHS): a thick rounded stroke along
    # the stock centre-line fills the blob and leaves open counters
    # where the centre-line loops (0/6/8/9), matching the stock solid
    # goo shapes instead of a hollow font-glyph ring.
    def _grad_col_cf(t):
        # Rainbow ramp fitted to the stock preview ink (21 bins over
        # the global field t); end bins keep the CF_STOPS hues.
        _ramp = [(0.00,(248,92,52)),(0.05,(240,110,40)),(0.10,(227,90,27)),(0.15,(236,98,27)),(0.20,(229,126,25)),(0.25,(224,162,23)),(0.30,(210,192,24)),(0.35,(185,205,37)),(0.40,(164,207,54)),(0.45,(156,204,76)),(0.50,(158,205,67)),(0.55,(131,201,127)),(0.60,(112,200,199)),(0.65,(113,196,211)),(0.70,(114,185,226)),(0.75,(130,171,236)),(0.80,(148,156,231)),(0.85,(155,149,228)),(0.90,(164,149,218)),(0.95,(170,155,225)),(1.00,(182,158,228))]
        t = min(1.0, max(0.0, t))
        for i in range(len(_ramp)-1):
            if _ramp[i][0] <= t <= _ramp[i+1][0]:
                f = (t-_ramp[i][0])/(_ramp[i+1][0]-_ramp[i][0]); c0,c1 = _ramp[i][1],_ramp[i+1][1]
                return tuple(int(c0[k]+(c1[k]-c0[k])*f) for k in range(3))
        return _ramp[-1][1]
    _tkey = ("t" if row == 0 else "b") + str(int(v))
    if _tkey in CF_TRACED.get("tiles", {}):
        # Traced-preview digits (1/0 top, 0/9 bottom): outline
        # polygons from CF_TRACED, rainbow field fitted to the stock
        # preview (t = 0.000404*gx + 0.002262*gy - 0.092 in 450
        # coords), traced white gloss polygons clipped inside.
        from PIL import Image as _TImg, ImageDraw as _TDraw, ImageFilter as _TFil
        _tr = CF_TRACED["tiles"][_tkey]; _SS = 3
        _mk = _TImg.new("L", (Wd*_SS, Hd*_SS), 0); _md = _TDraw.Draw(_mk)
        for _p in _tr["polys"]:
            _pts = [(x*Wd*_SS, y*Hd*_SS) for x, y in _p["pts"]]
            _md.polygon(_pts, fill=0 if _p["hole"] else 255)
        alpha = _mk.resize((Wd, Hd), _TImg.LANCZOS)
        grad = Image.new("RGBA", (Wd, Hd), (0,0,0,0)); gd = grad.load()
        for yy in range(Hd):
            for xx in range(Wd):
                _t = 0.000404*(_tr["ox"]+xx) + 0.002262*(_tr["oy"]+yy) - 0.092
                gd[xx,yy] = (*_grad_col_cf(_t), 255)
        grad.putalpha(alpha)
        _gl = _TImg.new("RGBA", (Wd, Hd), (0,0,0,0)); _gd2 = _TDraw.Draw(_gl)
        for _gp in _tr["gloss"]:
            _gd2.polygon([(x*Wd, y*Hd) for x, y in _gp], fill=(255,255,255,235))
        _gl = _gl.filter(_TFil.GaussianBlur(1.2))
        grad = _TImg.alpha_composite(grad, _gl)
        return _png_bytes(grad)
    alpha = _goo_alpha(v, Wd, Hd)  # default goo extent box (0.03,0.02,0.97,0.98); per-digit boxes measured worse
    grad = Image.new("RGBA", (Wd, Hd), (0,0,0,0)); gd = grad.load()
    # Rainbow profile sampled from the stock preview (top red/orange
    # through green/cyan to blue/purple at the bottom), plus a slight
    # hue advance across each tile (stock tiles shift hue left->right).
    stops = CF_STOPS
    def _grad_col(t):
        t = min(1.0, max(0.0, t))
        for i in range(len(stops)-1):
            if stops[i][0] <= t <= stops[i+1][0]:
                f = (t-stops[i][0])/(stops[i+1][0]-stops[i][0]); c0,c1 = stops[i][1],stops[i+1][1]
                return tuple(int(c0[k]+(c1[k]-c0[k])*f) for k in range(3))
        return stops[-1][1]
    for yy in range(Hd):
        t = (row * Hd + yy) / max(2*Hd-1,1)  # one rainbow across both stacked rows (stock goo gradient)
        for xx in range(Wd): gd[xx,yy] = (*_grad_col(t + 0.15 * (xx / max(Wd-1,1) - 0.5)),255)
    grad.putalpha(alpha)
    if (row, int(v)) in GOO_GLOSS:
        from PIL import Image as _GlImg, ImageDraw as _GlDraw, ImageFilter as _GlFil, ImageChops as _GlCh
        _gl = _GlImg.new("RGBA", (Wd, Hd), (0,0,0,0)); _gd = _GlDraw.Draw(_gl)
        for _cx, _cy, _rx, _ry in GOO_GLOSS[(row, int(v))]:
            _gd.ellipse([(_cx-_rx)*Wd, (_cy-_ry)*Hd, (_cx+_rx)*Wd, (_cy+_ry)*Hd], fill=(255,255,255,235))
        _gl = _gl.filter(_GlFil.GaussianBlur(2))
        # Clip gloss to the eroded digit mask: unclipped ellipses leak
        # white blobs onto the black background outside the goo tube.
        _inside = alpha.filter(_GlFil.MinFilter(9))
        _gl.putalpha(_GlCh.multiply(_gl.split()[3], _inside))
        grad = _GlImg.alpha_composite(grad, _gl)
    # No gloss overlay: measured on stock tiles the gloss is a
    # broad pale tube interior, and every fixed ellipse variant
    # tried (off/weak/original/strong, repositioned) scored worse
    # than none against the stock preview; speckle and NW
    # highlight-band variants also scored worse, so none ship.
    if lean:  # shipped tiles carry the row-common goo lean (CF_ROW_LEAN)
        _la, _ls = CF_ROW_LEAN[row]
        grad = _pos_transform(grad, _la, 1.0, _ls)
    return _png_bytes(grad)
def colorform_elements():
    # Four digit positions; hour-tens blank in 12h when hour < 10,
    # mirroring quad_elements() but with bitmap digits.
    pos = [(36,103),(171,27),(146,248),(293,175)]  # traced stock tile origins (orig 456 -> 450)
    def digits(x,y,expr,blank_lt10=False):
        out=[]
        for v in range(10):
            img=f'<PartImage x="{x}" y="{y}" width="149" height="188"><Image resource="digit_{"t" if y < 150 else "b"}_{v}"/></PartImage>'
            out.append((v,img))
        exprs=""; comps=""
        for v,img in out:
            nm=f"d{v}_{x}_{y}"
            exprs+=f'<Expression name="{nm}">{expr} == {v}</Expression>'
            comps+=f'<Compare expression="{nm}">{img}</Compare>'
        return f'<Condition><Expressions>{exprs}</Expressions>{comps}</Condition>'
    ht12=digits(pos[0][0],pos[0][1],"floor([HOUR_1_12]/10)")
    ht12=f'<Condition><Expressions><Expression name="cfht">[HOUR_1_12] &gt;= 10</Expression></Expressions><Compare expression="cfht">{ht12}</Compare></Condition>'
    q12 = ht12 + digits(pos[1][0],pos[1][1],"[HOUR_1_12]%10") + digits(pos[2][0],pos[2][1],"floor([MINUTE]/10)") + digits(pos[3][0],pos[3][1],"[MINUTE]%10")
    q24 = digits(pos[0][0],pos[0][1],"floor([HOUR_0_23]/10)") + digits(pos[1][0],pos[1][1],"[HOUR_0_23]%10") + digits(pos[2][0],pos[2][1],"floor([MINUTE]/10)") + digits(pos[3][0],pos[3][1],"[MINUTE]%10")
    return (f'<Condition><Expressions><Expression name="cq12">[IS_24_HOUR_MODE] == 0</Expression><Expression name="cq24">[IS_24_HOUR_MODE] == 1</Expression></Expressions>'
            f'<Compare expression="cq12">{q12}</Compare><Compare expression="cq24">{q24}</Compare></Condition>')

def colorform_stacked_art():
    # Stacked-layout art traced from the stock preview (450 coords):
    # THU letters rise diagonally at the top-left (ink centres
    # T(72,85) H(88,73) U(104,57), ~20x24 ink), the dark date pill
    # sits at (122,15)-(173,57), white sparkles sit in the digit
    # gaps, and the satellite goo drops are the detached coloured
    # components (left dot, bottom-left comma, top-right pair,
    # right dot, bottom comma).  The pill + text ride in one
    # -28-degree Group so the pair tilts like the stock pill.
    art = ""
    _days = [(1, "SUN"), (2, "MON"), (3, "TUE"), (4, "WED"), (5, "THU"), (6, "FRI"), (7, "SAT")]
    _dexprs = "".join(f'<Expression name="cfd{_d}">[DAY_OF_WEEK] == {_d}</Expression>' for _d, _ in _days)
    _dcomps = "".join(
        f'<Compare expression="cfd{_d}">'
        + _parttext(53, 66, 38, 38, 27, "#FFF47415", _n3[0], [], angle=-32, ambient=153)
        + _parttext(69, 54, 38, 38, 27, "#FFE4CB16", _n3[1], [], angle=-32, ambient=153)
        + _parttext(85, 38, 38, 38, 27, "#FFABDF1C", _n3[2], [], angle=-32, ambient=153)
        + '</Compare>'
        for _d, _n3 in _days
    )
    art += f'<Condition><Expressions>{_dexprs}</Expressions>{_dcomps}</Condition>'
    art += ('<PartDraw x="120" y="14" width="56" height="40" angle="-28"><Variant mode="AMBIENT" target="alpha" value="0"/><RoundRectangle x="0" y="0" width="56" height="40" cornerRadiusX="18" cornerRadiusY="18"><Fill color="#FF25253D"/></RoundRectangle></PartDraw>'
            + _parttext(120, 16, 56, 36, 24, "#FFAE92EC", "%s", ["[DAY_Z]"], angle=-28, ambient=153))
    for _sx, _sy, _ss in [(173, 50, 30), (148, 230, 28), (384, 278, 32), (340, 240, 24)]:
        art += f'<PartImage x="{_sx}" y="{_sy}" width="{_ss}" height="{_ss}"><Image resource="sparkle"/></PartImage>'
    # Satellite goo drops ship as one traced full-canvas bitmap
    # (cf_drops.png, CF_TRACED drops) under the sparkles.
    art += '<PartImage x="0" y="0" width="450" height="450"><Image resource="cf_drops"/></PartImage>'
    return art

def cf_drops_png():
    # Traced satellite drops (CF_TRACED["drops"], global 450 coords):
    # rainbow field fill + traced white gloss, 3x supersampled.
    from PIL import Image as _DImg, ImageDraw as _DDraw, ImageFilter as _DFil
    SS = 3
    img = _DImg.new("RGBA", (450*SS, 450*SS), (0,0,0,0)); d = _DDraw.Draw(img)
    for _drop in CF_TRACED.get("drops", []):
        for _poly in _drop["polys"]:
            d.polygon([(x*SS, y*SS) for x, y in _poly], fill=(255,255,255,255))
    mask = img.split()[3]
    grad = _DImg.new("RGBA", (450*SS, 450*SS), (0,0,0,0)); gp = grad.load()
    for yy in range(450*SS):
        for xx in range(0, 450*SS, SS):
            _t = 0.000404*xx/SS*1.0 + 0.002262*yy/SS - 0.092
            _t = min(1.0, max(0.0, _t)); _c = CF_STOPS[-1][1]
            for i in range(len(CF_STOPS)-1):
                if CF_STOPS[i][0] <= _t <= CF_STOPS[i+1][0]:
                    _f = (_t-CF_STOPS[i][0])/(CF_STOPS[i+1][0]-CF_STOPS[i][0]); _c0,_c1 = CF_STOPS[i][1],CF_STOPS[i+1][1]
                    _c = tuple(int(_c0[k]+(_c1[k]-_c0[k])*_f) for k in range(3)); break
            for _dx in range(SS): gp[xx+_dx, yy] = (*_c, 255)
    grad.putalpha(mask)
    gd2 = _DDraw.Draw(grad)
    for _drop in CF_TRACED.get("drops", []):
        for _gp in _drop["gloss"]:
            gd2.polygon([(x*SS, y*SS) for x, y in _gp], fill=(255,255,255,235))
    grad = grad.resize((450,450), _DImg.LANCZOS)
    return _png_bytes(grad)

def audit_extras(slug):
    # Group D animation/element audit (stock sources in SPEC comments):
    # time/accelerometer-driven live elements that a static bg.png
    # cannot express. All Transforms use WFF sources ([SECOND],
    # [MILLISECOND], [ACCELEROMETER_X/Y]); Groups rotate about centre.
    if slug == "abstract":
        return ""  # no stock live element beyond hands+bulb (default tick style none)
    if slug == "shapes":
        return ""  # Lottie markers are BACKGROUND dial art (jse.java:140-141), not live overlays
    if slug == "ink":
        # TidalPool (jrp case9): anim_page_0..9, Duration 7000ms cycle.
        # WFF has no frame player; swap 10 own pool-overlay frames by
        # second (1s/frame approximation of the 0.7s stock cadence).
        out = []
        for i in range(10):
            img = f'<PartImage x="0" y="0" width="450" height="450"><Variant mode="AMBIENT" target="alpha" value="0"/><Image resource="ink_anim_{i}"/></PartImage>'
            out.append(f'<Condition><Expressions><Expression name="inkf{i}">[SECOND] % 10 == {i}</Expression></Expressions><Compare expression="inkf{i}">{img}</Compare></Condition>')
        return "".join(out)
    if slug == "weave":
        return ""  # pills are one background widget (pills.defs); no live pill overlays in stock
    if slug == "arts_culture":
        return ""  # more-info icons/summary are the hidden openinfo overlay, not the default face
    if slug == "curry":
        return ""  # rim arcs are dial/complication arcs in stock; no sweeping segment element
    return ""

def ink_frame_png(idx):
    # Own transparent pool-wisp overlay for Ink frame idx (of 10):
    # wisps rotated idx*36deg about centre, blurred like bg pool.
    from PIL import Image, ImageDraw, ImageFilter
    import random as _r
    img = Image.new("RGBA", (450,450), (0,0,0,0)); d = ImageDraw.Draw(img)
    rnd = _r.Random(100 + idx)
    base = idx * 0.628
    # Stock frame: pool swirl lives in the SE quadrant only, with a
    # bright curl along the bottom rim; the NW half stays near-black.
    for _i in range(28):
        a = base * 0.15 + rnd.uniform(-0.5, 1.6); rr = rnd.uniform(55, 175)
        cx, cy = 225 + rr*math.cos(a)*0.92, 225 + rr*math.sin(a)*0.8
        w, h = rnd.uniform(26,90), rnd.uniform(9,26)
        d.ellipse([cx-w,cy-h,cx+w,cy+h], fill=(200,200,215,rnd.randint(16,48)))
    d.arc([28,28,422,422], 25, 85, fill=(232,232,242,85), width=15)
    for _i in range(14):  # bright rim curl along the lower edge
        a = math.radians(rnd.uniform(18, 100)); rr = rnd.uniform(150, 195)
        cx, cy = 225 + rr*math.cos(a), 225 + rr*math.sin(a)
        d.ellipse([cx-30,cy-10,cx+30,cy+10], fill=(225,225,238,rnd.randint(28,60)))
    img = img.filter(ImageFilter.GaussianBlur(11))
    return _png_bytes(img)

def _wf_pilot(slug):
    spec = SPEC[slug]
    _opts = "".join(f'<ColorOption id="{oid}" displayName="{name}" colors="{col}"/>' for oid, name, col in spec["flavor_opts"])
    if slug == "pilot":
        _cmt = "Original WFF redraw mirroring stock PilotWatchFaceService (jrd/PilotTextElement/StandardDateElement); own fonts/artwork."
        _lcfg = '<ListConfiguration id="tickStyle" displayName="Ticks" defaultValue="dots"><ListOption id="dots" displayName="Dots"/><ListOption id="dashes" displayName="Dashes"/></ListConfiguration>'
        _dots, _dashes = ['<Variant mode="AMBIENT" target="alpha" value="150"/>'], ['<Variant mode="AMBIENT" target="alpha" value="150"/>']
        for _m in range(60):
            _a = math.radians(_m * 6)
            _s, _c = math.sin(_a), -math.cos(_a)
            if _m % 15 == 0:
                _dots.append(f'<Ellipse x="{225 + 213 * _s - 8.5:.1f}" y="{225 + 213 * _c - 8.5:.1f}" width="17" height="17"><Fill color="[CONFIGURATION.themeColor.0]"/></Ellipse>')
                _dashes.append(f'<Line startX="{225 + 203 * _s:.1f}" startY="{225 + 203 * _c:.1f}" endX="{225 + 221 * _s:.1f}" endY="{225 + 221 * _c:.1f}"><Stroke color="[CONFIGURATION.themeColor.0]" thickness="4" cap="ROUND"/></Line>')
            elif _m % 5 == 0:
                _ln = f'<Line startX="{225 + 203 * _s:.1f}" startY="{225 + 203 * _c:.1f}" endX="{225 + 221 * _s:.1f}" endY="{225 + 221 * _c:.1f}"><Stroke color="[CONFIGURATION.themeColor.0]" thickness="4" cap="ROUND"/></Line>'
                _dots.append(_ln); _dashes.append(_ln)
            else:
                _ln = f'<Line startX="{225 + 212 * _s:.1f}" startY="{225 + 212 * _c:.1f}" endX="{225 + 221 * _s:.1f}" endY="{225 + 221 * _c:.1f}"><Stroke color="[CONFIGURATION.themeColor.0]" thickness="2" cap="ROUND"/></Line>'
                _dots.append(_ln); _dashes.append(_ln)
        scene = (f'<ListConfiguration id="tickStyle">'
                 f'<ListOption id="dots"><PartDraw x="0" y="0" width="450" height="450">{"".join(_dots)}</PartDraw></ListOption>'
                 f'<ListOption id="dashes"><PartDraw x="0" y="0" width="450" height="450">{"".join(_dashes)}</PartDraw></ListOption>'
                 f'</ListConfiguration>')
        for _lab, _nx, _ny, _nw in [("12", 155, 30, 140), ("6", 175, 320, 100), ("9", 27, 175, 100)]:
            scene += _parttext(_nx, _ny, _nw, 100, 77, "[CONFIGURATION.themeColor.0]", _lab, [], ambient=160, cdata=False)
        for _lab, _nx, _ny, _ang in [("1", 262, 59, 30), ("2", 319, 116, 60), ("4", 319, 270, -60), ("5", 262, 327, -30), ("7", 108, 327, 30), ("8", 51, 270, 60), ("10", 51, 116, -60), ("11", 108, 59, -30)]:
            scene += _parttext(_nx, _ny, 80, 64, 44, "[CONFIGURATION.themeColor.0]", _lab, [], ambient=160, angle=_ang, family="noncard", cdata=False)
    else:
        _cmt = "Original WFF redraw mirroring stock PilotBoldWatchFaceService (jrl/PilotBoldTextElement/StandardDateElement); own fonts/artwork."
        _lcfg = '<ListConfiguration id="tickStyle" displayName="Ticks" defaultValue="cardinal"><ListOption id="cardinal" displayName="Ticks"/><ListOption id="none" displayName="None"/></ListConfiguration>'
        _card = ['<Variant mode="AMBIENT" target="alpha" value="150"/>']
        for _m in range(60):
            _a = math.radians(_m * 6)
            _s, _c = math.sin(_a), -math.cos(_a)
            if _m % 5 == 0:
                _r0 = 203.5 if _m % 15 == 0 else 180.5; _r1 = 218.5
                _x0, _y0 = 225 + _r0 * _s, 225 + _r0 * _c
                _x1, _y1 = 225 + _r1 * _s, 225 + _r1 * _c
                _card.append(f'<Line startX="{_x0:.1f}" startY="{_y0:.1f}" endX="{_x1:.1f}" endY="{_y1:.1f}"><Stroke color="[CONFIGURATION.themeColor.0]" thickness="7" cap="ROUND"/></Line>')
                _card.append(f'<Ellipse x="{_x0 - 3.5:.1f}" y="{_y0 - 3.5:.1f}" width="7" height="7"><Fill color="[CONFIGURATION.themeColor.0]"/></Ellipse>')
                _card.append(f'<Ellipse x="{_x1 - 3.5:.1f}" y="{_y1 - 3.5:.1f}" width="7" height="7"><Fill color="[CONFIGURATION.themeColor.0]"/></Ellipse>')
            else:
                _card.append(f'<Line startX="{225 + 203 * _s:.1f}" startY="{225 + 203 * _c:.1f}" endX="{225 + 221 * _s:.1f}" endY="{225 + 221 * _c:.1f}"><Stroke color="[CONFIGURATION.themeColor.0]" thickness="1.2" cap="ROUND"/></Line>')
        scene = (f'<ListConfiguration id="tickStyle">'
                 f'<ListOption id="cardinal"><PartDraw x="0" y="0" width="450" height="450">{"".join(_card)}</PartDraw></ListOption>'
                 f'<ListOption id="none"><Group name="noTicks" x="0" y="0" width="1" height="1"/></ListOption>'
                 f'</ListConfiguration>')
        for _lab, _nx, _ny, _nw in [("12", 145, 29, 160), ("6", 165, 293, 120), ("9", 24, 160, 120)]:
            scene += _parttext(_nx, _ny, _nw, 130, 113, "[CONFIGURATION.themeColor.0]", _lab, [], ambient=160, cdata=False)
    scene += ('<PartDraw x="340" y="203" width="65" height="45"><Variant mode="AMBIENT" target="alpha" value="180"/>'
              '<RoundRectangle x="0" y="0" width="65" height="45" cornerRadiusX="11" cornerRadiusY="11">'
              '<Stroke color="[CONFIGURATION.themeColor.0]" thickness="3.5"/></RoundRectangle></PartDraw>')
    scene += _parttext(342, 205, 61, 41, 28, "#FFFFFFFF", "%s", ["[DAY_Z]"], family="datefont")
    scene += ('<AnalogClock x="0" y="0" width="450" height="450">'
              '<HourHand resource="hour_hand" x="208" y="90" width="35" height="152" pivotX="0.5" pivotY="0.88816" tintColor="[CONFIGURATION.themeColor.1]"><Variant mode="AMBIENT" target="alpha" value="160"/></HourHand>'
              '<MinuteHand resource="minute_hand" x="221" y="26" width="9" height="204" pivotX="0.5" pivotY="0.97549"><Variant mode="AMBIENT" target="alpha" value="160"/></MinuteHand>'
              '<SecondHand resource="second_hand" x="224" y="18" width="3" height="208" pivotX="0.5" pivotY="0.99519" tintColor="[CONFIGURATION.themeColor.2]"><Variant mode="AMBIENT" target="alpha" value="0"/></SecondHand>'
              '</AnalogClock>'
              '<PartDraw x="220" y="220" width="10" height="10"><Variant mode="AMBIENT" target="alpha" value="0"/><Ellipse x="0" y="0" width="10" height="10"><Fill color="[CONFIGURATION.themeColor.2]"/></Ellipse></PartDraw>')
    userconf = f'\n  <UserConfigurations><ColorConfiguration id="themeColor" displayName="Color" defaultValue="sage">{_opts}</ColorConfiguration>{_lcfg}</UserConfigurations>'
    return (f'<?xml version="1.0"?>\n<!-- {_cmt} -->\n'
            f'<WatchFace width="450" height="450">\n  <Metadata key="CLOCK_TYPE" value="ANALOG"/>\n  <Metadata key="PREVIEW_TIME" value="10:09:36"/>{userconf}\n  <Scene backgroundColor="#FF000000">\n{scene}\n  </Scene>\n</WatchFace>\n')

def _wf_bold_utility():
    def _bd(x, y, expr):
        return _parttext(x, y, 142, 190, 148, "#FFB8C5FF", "%d", [expr])
    _h12 = _bd(65, 30, "floor([HOUR_1_12]/10)") + _bd(160, 30, "[HOUR_1_12]%10")
    _h24 = _bd(65, 30, "floor([HOUR_0_23]/10)") + _bd(160, 30, "[HOUR_0_23]%10")
    _hrs = f'<Condition><Expressions><Expression name="bq12">[IS_24_HOUR_MODE] == 0</Expression><Expression name="bq24">[IS_24_HOUR_MODE] == 1</Expression></Expressions><Compare expression="bq12">{_h12}</Compare><Compare expression="bq24">{_h24}</Compare></Condition>'
    _mins = _bd(68, 220, "floor([MINUTE]/10)") + _bd(160, 220, "[MINUTE]%10")
    scene = ('<PartImage x="0" y="0" width="450" height="450"><Image resource="bg"/></PartImage>'
             + _hrs + _mins
             + '<PartDraw x="296" y="179" width="91" height="91"><Variant mode="AMBIENT" target="alpha" value="0"/><Ellipse x="0" y="0" width="91" height="91"><Fill color="#33E3FBA1"/></Ellipse></PartDraw>'
             + _parttext(296, 177, 91, 91, 56, "#FFE3FBA1", "%s", ["[SECOND_Z]"], ambient=0)
             + _parttext(46, 197, 140, 48, 54, "#FF7286E4", "%s", ["[DAY_OF_WEEK_S]"], align="END")
             + _parttext(186, 197, 84, 48, 54, "#FF7286E4", "%s", ["[DAY_Z]"], align="START")
             + _et_norm(arc_slots("bold_utility")))
    return ('<?xml version="1.0"?>\n'
            '<!-- Original WFF redraw matching stock boldutility20 (COMPLICATIONS_LAYOUT_STYLES=3); own fonts/artwork. -->\n'
            '<WatchFace width="450" height="450">\n  <Metadata key="CLOCK_TYPE" value="DIGITAL"/>\n  <Metadata key="PREVIEW_TIME" value="10:09:36"/>\n'
            f'  <Scene backgroundColor="#FF000000">\n{scene}\n  </Scene>\n</WatchFace>\n')

def _wf_expedition():
    spec = SPEC["expedition"]
    _ticks = []
    for _i in range(120):
        if _i % 10 == 0: continue
        _a = math.radians(_i * 3); _s, _c = math.sin(_a), -math.cos(_a)
        _ticks.append(f'<Line startX="{225 + 214.0 * _s:.1f}" startY="{225 + 214.0 * _c:.1f}" endX="{225 + 224.5 * _s:.1f}" endY="{225 + 224.5 * _c:.1f}"><Stroke color="#FF222720" thickness="2"/></Line>')
    for _h in range(12):
        _a = math.radians(_h * 30); _s, _c = math.sin(_a), -math.cos(_a)
        _ticks.append(f'<Line startX="{225 + 209.5 * _s:.1f}" startY="{225 + 209.5 * _c:.1f}" endX="{225 + 224.5 * _s:.1f}" endY="{225 + 224.5 * _c:.1f}"><Stroke color="#FF9BA69B" thickness="4"/></Line>')
    _ticks.append('<Ellipse x="59" y="59" width="332" height="332"><Fill color="#FF202320"/></Ellipse>')
    _ticks.append('<Ellipse x="88" y="88" width="274" height="274"><Fill color="#FF000000"/></Ellipse>')
    for _i in range(120):
        _a = math.radians(_i * 3); _s, _c = math.sin(_a), -math.cos(_a)
        _ticks.append(f'<Line startX="{225 + 137.5 * _s:.1f}" startY="{225 + 137.5 * _c:.1f}" endX="{225 + 146.5 * _s:.1f}" endY="{225 + 146.5 * _c:.1f}"><Stroke color="#FF5A615A" thickness="2.2"/></Line>')
    for _k in range(30):
        _deg = _k * 12 + 6
        if _deg in (18, 30, 42): continue
        _a = math.radians(_deg); _s, _c = math.sin(_a), -math.cos(_a)
        _ticks.append(f'<Line startX="{225 + 149.0 * _s:.1f}" startY="{225 + 149.0 * _c:.1f}" endX="{225 + 163.5 * _s:.1f}" endY="{225 + 163.5 * _c:.1f}"><Stroke color="#FF404440" thickness="3.5"/></Line>')
    _sec_labels = []
    for _sv in [0] + list(range(10, 60, 2)):
        _a0 = (_sv * 6 - 6) % 360; _a1 = (_sv * 6 + 6) % 360
        _sec_labels.append(f'<PartText x="0" y="0" width="450" height="450"><Variant mode="AMBIENT" target="alpha" value="0"/><TextCircular centerX="225" centerY="225" width="312" height="312" startAngle="{_a0}" endAngle="{_a1}" direction="CLOCKWISE" align="CENTER"><Font family="monofont" size="16" weight="BOLD" color="#FF96A196">{_sv:02d}</Font></TextCircular></PartText>')
    _sec_labels.append('<PartText x="0" y="0" width="450" height="450"><Variant mode="AMBIENT" target="alpha" value="0"/><TextCircular centerX="225" centerY="225" width="312" height="312" startAngle="8" endAngle="20" direction="CLOCKWISE" align="CENTER"><Font family="monofont" size="16" weight="BOLD" color="#FFC7CEC7"><Template><![CDATA[%s]]><Parameter expression="[SECOND_Z]"/></Template></Font></TextCircular></PartText>')
    _sec_labels.append('<PartText x="0" y="0" width="450" height="450"><Variant mode="AMBIENT" target="alpha" value="0"/><TextCircular centerX="225" centerY="225" width="312" height="312" startAngle="19" endAngle="49" direction="CLOCKWISE" align="CENTER"><Font family="monofont" size="16" weight="BOLD" color="#FFC7CEC7">SECONDS</Font></TextCircular></PartText>')
    _ecirc = ('<PartText x="0" y="0" width="236" height="236"><TextCircular centerX="118" centerY="118" width="190" height="190" '
              'startAngle="324" endAngle="36" direction="CLOCKWISE" align="CENTER">'
              '<Font family="facefont" size="22" weight="BOLD" color="#FFE8EAED">'
              '<Template><![CDATA[%s]]><Parameter expression="[COMPLICATION.TEXT]"/></Template></Font></TextCircular></PartText>')
    _etrack = ('<PartDraw x="0" y="0" width="236" height="236"><Arc centerX="118" centerY="118" width="190" height="190" startAngle="324" endAngle="396"><Stroke color="#4DADC3AD" thickness="24" cap="ROUND"/></Arc></PartDraw>')
    _arc8 = (f'<ComplicationSlot slotId="arc8" x="107" y="107" width="236" height="236" supportedTypes="SHORT_TEXT LONG_TEXT">'
             f'<DefaultProviderPolicy defaultSystemProvider="EMPTY" defaultSystemProviderType="SHORT_TEXT"/>'
             f'<BoundingArc centerX="118" centerY="118" width="190" height="190" thickness="36" startAngle="324" endAngle="36"/>'
             f'<Complication type="SHORT_TEXT">{_etrack}{_ecirc}</Complication><Complication type="LONG_TEXT">{_etrack}{_ecirc}</Complication></ComplicationSlot>')
    _clk = ('<Condition><Expressions><Expression name="exp12">[IS_24_HOUR_MODE] == 0</Expression><Expression name="exp24">[IS_24_HOUR_MODE] == 1</Expression></Expressions>'
            '<Compare expression="exp12">'
            '<DigitalClock x="0" y="0" width="450" height="450">'
            '<TimeText format="hh" hourFormat="12" align="END" x="117" y="144" width="82" height="58"><Variant mode="AMBIENT" target="alpha" value="190"/><Font family="facefont" size="58" weight="MEDIUM" color="#FFD8DDD8"/></TimeText>'
            '<TimeText format="mm" hourFormat="12" align="START" x="206" y="144" width="82" height="58"><Variant mode="AMBIENT" target="alpha" value="190"/><Font family="facefont" size="58" weight="MEDIUM" color="#FFD8DDD8"/></TimeText>'
            '</DigitalClock>'
            '<PartText x="192" y="140" width="20" height="58"><Variant mode="AMBIENT" target="alpha" value="190"/><Text align="CENTER"><Font family="facefont" size="58" weight="MEDIUM" color="#FFD8DDD8"><![CDATA[:]]></Font></Text></PartText>'
            '<PartDraw x="289" y="160" width="38" height="29"><RoundRectangle x="0" y="0" width="38" height="29" cornerRadiusX="9" cornerRadiusY="9"><Fill color="#FF292C29"/></RoundRectangle></PartDraw>'
            + _parttext(289, 160, 38, 29, 21, "#FF9BA69B", "%s", ["[AMPM_STRING_SHORT]"], family="monofont")
            + '</Compare><Compare expression="exp24">'
            '<DigitalClock x="0" y="0" width="450" height="450">'
            '<TimeText format="hh" hourFormat="24" align="END" x="135" y="144" width="82" height="58"><Variant mode="AMBIENT" target="alpha" value="190"/><Font family="facefont" size="58" weight="MEDIUM" color="#FFD8DDD8"/></TimeText>'
            '<TimeText format="mm" hourFormat="24" align="START" x="230" y="144" width="82" height="58"><Variant mode="AMBIENT" target="alpha" value="190"/><Font family="facefont" size="58" weight="MEDIUM" color="#FFD8DDD8"/></TimeText>'
            '</DigitalClock>'
            '<PartText x="213" y="140" width="20" height="58"><Variant mode="AMBIENT" target="alpha" value="190"/><Text align="CENTER"><Font family="facefont" size="58" weight="MEDIUM" color="#FFD8DDD8"><![CDATA[:]]></Font></Text></PartText>'
            '</Compare></Condition>')
    _div = ('<PartDraw x="0" y="0" width="450" height="450">'
            '<RoundRectangle x="90" y="204" width="97" height="38" cornerRadiusX="19" cornerRadiusY="19"><Stroke color="#FF2F332F" thickness="3.5"/></RoundRectangle>'
            '<RoundRectangle x="195" y="204" width="60" height="38" cornerRadiusX="19" cornerRadiusY="19"><Stroke color="#FF2F332F" thickness="3.5"/></RoundRectangle>'
            '<RoundRectangle x="263" y="204" width="97" height="38" cornerRadiusX="19" cornerRadiusY="19"><Stroke color="#FF2F332F" thickness="3.5"/></RoundRectangle>'
            '<Line startX="187" startY="223" endX="195" endY="223"><Stroke color="#FF2F332F" thickness="3.5"/></Line>'
            '<Line startX="255" startY="223" endX="263" endY="223"><Stroke color="#FF2F332F" thickness="3.5"/></Line>'
            '<Line startX="225" startY="242" endX="225" endY="359"><Stroke color="#FF2F332F" thickness="3.5"/></Line>'
            '<Ellipse x="223" y="357" width="4" height="4"><Fill color="#FF2F332F"/></Ellipse></PartDraw>')
    _cards = ('<PartImage x="207" y="22" width="36" height="30"><Image resource="cardinal_top"/></PartImage>'
              '<PartDraw x="220" y="30" width="10" height="10"><Ellipse x="0" y="0" width="10" height="10"><Fill color="#FFAEC4AE"/></Ellipse></PartDraw>'
              '<PartDraw x="0" y="0" width="450" height="450">'
              '<Ellipse x="22" y="211" width="28" height="28"><Fill color="#FF485741"/></Ellipse>'
              '<Ellipse x="211" y="400" width="28" height="28"><Fill color="#FF485741"/></Ellipse>'
              '<Ellipse x="400" y="211" width="28" height="28"><Fill color="#FF485741"/></Ellipse></PartDraw>'
              '<PartImage x="28" y="217" width="16" height="16"><Image resource="cardinal_arrow_l"/></PartImage>'
              '<PartImage x="217" y="406" width="16" height="16"><Image resource="cardinal_arrow_b"/></PartImage>'
              '<PartImage x="406" y="217" width="16" height="16"><Image resource="cardinal_arrow_r"/></PartImage>')
    _slots_et = _et_norm(slot_elements(spec, "expedition") + arc_slots("expedition") + _arc8)
    _sec_dot = ('<Group name="expSec" x="0" y="0" width="450" height="450" pivotX="0.5" pivotY="0.5">'
                '<Variant mode="AMBIENT" target="alpha" value="0"/><Transform target="angle" value="[SECOND] * 6"/>'
                '<PartDraw x="215" y="69" width="20" height="20"><Ellipse x="0" y="0" width="20" height="20"><Fill color="#808FA885"/></Ellipse>'
                '<Ellipse x="5" y="5" width="10" height="10"><Fill color="#FFC7DEC1"/></Ellipse></PartDraw></Group>')
    scene = ('<PartImage x="0" y="0" width="450" height="450"><Image resource="bg"/></PartImage>'
             f'<PartDraw x="0" y="0" width="450" height="450">{"".join(_ticks)}</PartDraw>'
             + "".join(_sec_labels) + _cards + _div + _slots_et + "\n  "
             + _clk
             + _parttext(90, 204, 97, 38, 21, "#FFD8DDD8", "%s-%s", ["[TIMEZONE_ABB]", "[AMPM_STRING_SHORT]"], family="monofont")
             + _parttext(195, 204, 60, 38, 21, "#FFD8DDD8", "%s", ["[DAY_OF_WEEK_S]"], family="monofont")
             + _parttext(263, 204, 97, 38, 21, "#FFD8DDD8", "%s %s", ["[MONTH_S]", "[DAY_Z]"], family="monofont")
             + _sec_dot)
    return ('<?xml version="1.0"?>\n'
            '<!-- Original WFF redraw matching stock expedition (COMPLICATIONS_LAYOUT_STYLES=4, TICK_STYLES=0); own fonts/artwork. -->\n'
            '<WatchFace width="450" height="450">\n  <Metadata key="CLOCK_TYPE" value="DIGITAL"/>\n  <Metadata key="PREVIEW_TIME" value="10:09:36"/>\n'
            f'  <Scene backgroundColor="#FF000000">\n{scene}\n  </Scene>\n</WatchFace>\n')

def _n2_bulb_slot(sid, x, y, s, disc_col, title_col, text_col, ring_col, ring_th, default_type="SHORT_TEXT", icon_top=False, icon_tint=None):
    _it = f' tintColor="{icon_tint}"' if icon_tint else ""
    _disc = f'<PartDraw x="0" y="0" width="{s}" height="{s}"><Ellipse x="0" y="0" width="{s}" height="{s}"><Fill color="{disc_col}"/></Ellipse></PartDraw>'
    _aw = s - 6 - ring_th; _ac = (s - 6) / 2
    _rg_arc = (f'<PartDraw x="3" y="3" width="{s - 6}" height="{s - 6}">'
               f'<Arc centerX="{_ac}" centerY="{_ac}" width="{_aw}" height="{_aw}" startAngle="215" endAngle="505"><Stroke color="#33FFFFFF" thickness="{ring_th}" cap="ROUND"/></Arc>'
               f'<Arc centerX="{_ac}" centerY="{_ac}" width="{_aw}" height="{_aw}" startAngle="215" endAngle="505">'
               f'<Transform target="endAngle" value="215 + ([COMPLICATION.RANGED_VALUE_VALUE] - [COMPLICATION.RANGED_VALUE_MIN]) * 290 / clamp([COMPLICATION.RANGED_VALUE_MAX] - [COMPLICATION.RANGED_VALUE_MIN], 1, 1000000)"/>'
               f'<Stroke color="{ring_col}" thickness="{ring_th}" cap="ROUND"/></Arc></PartDraw>')
    if icon_top:
        _tw, _ts, _tts, _isz = s - 8, 28, 18, 22
        _short = (_disc
                  + f'<PartImage x="{(s - _isz)//2}" y="12" width="{_isz}" height="{_isz}"{_it}><Variant mode="AMBIENT" target="alpha" value="170"/><Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]"/></PartImage>'
                  + _parttext(4, 34, _tw, 32, _ts, text_col, "%s", ["[COMPLICATION.TEXT]"])
                  + _parttext(4, 66, _tw, 22, _tts, title_col, "%s", ["[COMPLICATION.TITLE]"]))
        _long = (_disc
                 + _parttext(4, 20, _tw, 22, _tts, title_col, "%s", ["[COMPLICATION.TITLE]"])
                 + _parttext(4, 44, _tw, 34, 24, text_col, "%s", ["[COMPLICATION.TEXT]"]))
        _ranged = (_rg_arc
                   + _parttext(4, 34, _tw, 32, _ts, text_col, "%s", ["[COMPLICATION.TEXT]"])
                   + f'<PartImage x="{(s - _isz)//2}" y="68" width="{_isz}" height="{_isz}"{_it}><Variant mode="AMBIENT" target="alpha" value="170"/><Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]"/></PartImage>')
        _ms, _ps = 44, 72
    else:
        _tw, _ts, _tts, _isz = s - 8, 30, 20, 24
        _short = (_disc
                  + _parttext(4, 18, _tw, 22, _tts, title_col, "%s", ["[COMPLICATION.TITLE]"])
                  + _parttext(4, 32, _tw, 32, _ts, text_col, "%s", ["[COMPLICATION.TEXT]"])
                  + f'<PartImage x="{(s - _isz)//2}" y="66" width="{_isz}" height="{_isz}"{_it}><Variant mode="AMBIENT" target="alpha" value="170"/><Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]"/></PartImage>')
        _long = (_disc
                 + _parttext(4, 18, _tw, 22, _tts, title_col, "%s", ["[COMPLICATION.TITLE]"])
                 + _parttext(4, 42, _tw, 34, 24, text_col, "%s", ["[COMPLICATION.TEXT]"]))
        _ranged = (_rg_arc
                   + _parttext(4, 32, _tw, 32, _ts, text_col, "%s", ["[COMPLICATION.TEXT]"])
                   + f'<PartImage x="{(s - _isz)//2}" y="66" width="{_isz}" height="{_isz}"{_it}><Variant mode="AMBIENT" target="alpha" value="170"/><Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]"/></PartImage>')
        _ms, _ps = 44, 66
    _mo = (s - _ms) // 2; _po = (s - _ps) // 2
    _mono = _disc + f'<PartImage x="{_mo}" y="{_mo}" width="{_ms}" height="{_ms}"{_it}><Variant mode="AMBIENT" target="alpha" value="170"/><Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]"/></PartImage>'
    _small = _disc + f'<PartImage x="{_mo}" y="{_mo}" width="{_ms}" height="{_ms}"><Variant mode="AMBIENT" target="alpha" value="170"/><Image resource="[COMPLICATION.SMALL_IMAGE]"/></PartImage>'
    _photo = f'<PartImage x="{_po}" y="{_po}" width="{_ps}" height="{_ps}"><Image resource="[COMPLICATION.PHOTO_IMAGE]"/></PartImage>'
    _gp_arc = _rg_arc.replace(
        "([COMPLICATION.RANGED_VALUE_VALUE] - [COMPLICATION.RANGED_VALUE_MIN]) * 290 / clamp([COMPLICATION.RANGED_VALUE_MAX] - [COMPLICATION.RANGED_VALUE_MIN], 1, 1000000)",
        "clamp([COMPLICATION.GOAL_PROGRESS_VALUE] / clamp([COMPLICATION.GOAL_PROGRESS_TARGET_VALUE], 1, 1000000), 0, 1) * 290",
    )
    _goal = _ranged.replace(_rg_arc, _gp_arc)
    return (f'<ComplicationSlot slotId="{sid}" x="{x}" y="{y}" width="{s}" height="{s}" supportedTypes="{ALL_SLOT_TYPES}">'
            f'<DefaultProviderPolicy defaultSystemProvider="EMPTY" defaultSystemProviderType="{default_type}"/>'
            f'<BoundingOval x="0" y="0" width="{s}" height="{s}"/>'
            f'<Complication type="SHORT_TEXT">{_short}</Complication>'
            f'<Complication type="LONG_TEXT">{_long}</Complication>'
            f'<Complication type="MONOCHROMATIC_IMAGE">{_mono}</Complication>'
            f'<Complication type="SMALL_IMAGE">{_small}</Complication>'
            f'<Complication type="PHOTO_IMAGE">{_photo}</Complication>'
            f'<Complication type="RANGED_VALUE">{_ranged}</Complication>'
            f'<Complication type="GOAL_PROGRESS">{_goal}</Complication>'
            f'<Complication type="WEIGHTED_ELEMENTS">{_short}</Complication></ComplicationSlot>')

def _n2_arc_slot(q, x0, size, thick, start, end, ring_col, text_col, font_size, text_a0, text_a1, ccw, icon_sz, icon_tint=None, weighted=False):
    _c = size / 2; _aw = size - thick; _sw = end - start
    _dir = "COUNTER_CLOCKWISE" if ccw else "CLOCKWISE"
    _tcirc = (f'<PartText x="0" y="0" width="{size}" height="{size}"><Variant mode="AMBIENT" target="alpha" value="180"/>'
              f'<TextCircular centerX="{_c}" centerY="{_c}" width="{size - 9}" height="{size - 9}" startAngle="{text_a0}" endAngle="{text_a1}" direction="{_dir}" align="CENTER">'
              f'<Font family="facefont" size="{font_size}" weight="BOLD" color="{text_col}">'
              f'<Template><![CDATA[%s]]><Parameter expression="[COMPLICATION.TEXT]"/></Template></Font></TextCircular></PartText>')
    _tlong = _tcirc
    _track = (f'<PartDraw x="0" y="0" width="{size}" height="{size}">'
              f'<Arc centerX="{_c}" centerY="{_c}" width="{_aw}" height="{_aw}" startAngle="{start}" endAngle="{end}"><Stroke color="#FF333333" thickness="{thick}" cap="ROUND"/></Arc></PartDraw>')
    _ranged = (f'<PartDraw x="0" y="0" width="{size}" height="{size}">'
               f'<Arc centerX="{_c}" centerY="{_c}" width="{_aw}" height="{_aw}" startAngle="{start}" endAngle="{end}"><Stroke color="#FF333333" thickness="{thick}" cap="ROUND"/></Arc>'
               f'<Arc centerX="{_c}" centerY="{_c}" width="{_aw}" height="{_aw}" startAngle="{start}" endAngle="{end}">'
               f'<Transform target="endAngle" value="{start} + ([COMPLICATION.RANGED_VALUE_VALUE] - [COMPLICATION.RANGED_VALUE_MIN]) * {_sw} / clamp([COMPLICATION.RANGED_VALUE_MAX] - [COMPLICATION.RANGED_VALUE_MIN], 1, 1000000)"/>'
               f'<Stroke color="{ring_col}" thickness="{thick}" cap="ROUND"/></Arc></PartDraw>'
               f'<Group name="arcind{q}" x="0" y="0" width="{size}" height="{size}" pivotX="0.5" pivotY="0.5">'
               f'<Transform target="angle" value="{start} + ([COMPLICATION.RANGED_VALUE_VALUE] - [COMPLICATION.RANGED_VALUE_MIN]) * {_sw} / clamp([COMPLICATION.RANGED_VALUE_MAX] - [COMPLICATION.RANGED_VALUE_MIN], 1, 1000000)"/>'
               f'<PartDraw x="{size // 2 - 8}" y="0" width="16" height="16"><Ellipse x="0" y="0" width="16" height="16"><Fill color="#FF000000"/></Ellipse>'
               f'<Ellipse x="3" y="3" width="10" height="10"><Fill color="{ring_col}"/></Ellipse></PartDraw></Group>' + _tcirc)
    _goal = _ranged.replace(
        f"([COMPLICATION.RANGED_VALUE_VALUE] - [COMPLICATION.RANGED_VALUE_MIN]) * {_sw} / clamp([COMPLICATION.RANGED_VALUE_MAX] - [COMPLICATION.RANGED_VALUE_MIN], 1, 1000000)",
        f"clamp([COMPLICATION.GOAL_PROGRESS_VALUE] / clamp([COMPLICATION.GOAL_PROGRESS_TARGET_VALUE], 1, 1000000), 0, 1) * {_sw}",
    )
    _r = (size - thick) / 2; _a0 = math.radians(start)
    _ix = int(_c + _r * math.sin(_a0) - icon_sz // 2); _iy = int(_c - _r * math.cos(_a0) - icon_sz // 2)
    _it = f' tintColor="{icon_tint}"' if icon_tint else ""
    _icon = f'<PartImage x="{_ix}" y="{_iy}" width="{icon_sz}" height="{icon_sz}"{_it}><Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]"/></PartImage>'
    _types = "RANGED_VALUE SHORT_TEXT LONG_TEXT GOAL_PROGRESS WEIGHTED_ELEMENTS" if weighted else "RANGED_VALUE SHORT_TEXT LONG_TEXT GOAL_PROGRESS"
    _wt = f'<Complication type="WEIGHTED_ELEMENTS">{_track}{_tcirc}</Complication>' if weighted else ""
    return (f'<ComplicationSlot slotId="arc{q}" x="{x0}" y="{x0}" width="{size}" height="{size}" supportedTypes="{_types}">'
            f'<DefaultProviderPolicy defaultSystemProvider="EMPTY" defaultSystemProviderType="RANGED_VALUE"/>'
            f'<BoundingArc centerX="{_c}" centerY="{_c}" width="{size}" height="{size}" thickness="{thick}" startAngle="{start}" endAngle="{end}"/>'
            f'<Complication type="RANGED_VALUE">{_ranged}</Complication>'
            f'<Complication type="SHORT_TEXT">{_tcirc}{_icon}</Complication>'
            f'<Complication type="LONG_TEXT">{_tlong}</Complication>'
            f'<Complication type="GOAL_PROGRESS">{_goal}</Complication>{_wt}</ComplicationSlot>')

def _wf_analog_arcs():
    lines = ['    <PartImage x="0" y="0" width="450" height="450"><Image resource="bg"/></PartImage>']
    _dial = ['<Variant mode="AMBIENT" target="alpha" value="150"/>',
             '<Ellipse x="41" y="41" width="368" height="368"><Stroke color="#FF7A9EA4" thickness="2.2"/></Ellipse>',
             '<Ellipse x="59" y="59" width="332" height="332"><Stroke color="#FF7A9EA4" thickness="2.2"/></Ellipse>']
    for _m in range(60):
        if _m % 5 == 0: continue
        _a = math.radians(_m * 6); _s, _c = math.sin(_a), -math.cos(_a)
        _dial.append(f'<Line startX="{225 + 165 * _s:.1f}" startY="{225 + 165 * _c:.1f}" endX="{225 + 183 * _s:.1f}" endY="{225 + 183 * _c:.1f}"><Stroke color="#FF7A9EA4" thickness="1.5"/></Line>')
    for _h in range(12):
        _a = math.radians(_h * 30); _s, _c = math.sin(_a), -math.cos(_a)
        _dial.append(f'<Line startX="{225 + 154.5 * _s:.1f}" startY="{225 + 154.5 * _c:.1f}" endX="{225 + 183.5 * _s:.1f}" endY="{225 + 183.5 * _c:.1f}"><Stroke color="#FF7A9EA4" thickness="3.5"/></Line>')
    lines.append(f'    <PartDraw x="0" y="0" width="450" height="450">{"".join(_dial)}</PartDraw>')
    for _sid, _x, _y, _dpt in [("top", 175, 86, "MONOCHROMATIC_IMAGE"), ("right", 265, 175, "SHORT_TEXT"), ("left", 85, 175, "SHORT_TEXT"), ("bottom", 175, 264, "SHORT_TEXT")]:
        lines.append("    " + _n2_bulb_slot(_sid, _x, _y, 100, "#1EB0E4EC", "#FFB0E8EC", "#FFFFFFFF", "#FFB0E8EC", 6, _dpt, icon_top=True, icon_tint="#FFB0E8EC"))
    for _sid, _a0, _a1, _ccw in [("arc_nw", 285, 345, False), ("arc_ne", 15, 75, False), ("arc_sw", 195, 255, True), ("arc_se", 105, 165, True)]:
        _ta0, _ta1 = (_a1, _a0) if _ccw else (_a0, _a1)
        _dir = "COUNTER_CLOCKWISE" if _ccw else "CLOCKWISE"
        _tc = (f'<PartText x="0" y="0" width="430" height="430"><TextCircular centerX="215" centerY="215" width="406" height="406" startAngle="{_ta0}" endAngle="{_ta1}" direction="{_dir}" align="CENTER">'
               f'<Font family="facefont" size="24" weight="BOLD" color="#FFFFFFFF"><Template><![CDATA[%s]]><Parameter expression="[COMPLICATION.TEXT]"/></Template></Font></TextCircular></PartText>')
        _tl = _tc
        _rg = (f'<PartDraw x="0" y="0" width="430" height="430"><Arc centerX="215" centerY="215" width="414" height="414" startAngle="{_a0}" endAngle="{_a1}"><Stroke color="#33FFFFFF" thickness="12" cap="ROUND"/></Arc>'
               f'<Arc centerX="215" centerY="215" width="414" height="414" startAngle="{_a0}" endAngle="{_a1}">'
               f'<Transform target="endAngle" value="{_a0} + ([COMPLICATION.RANGED_VALUE_VALUE] - [COMPLICATION.RANGED_VALUE_MIN]) * 60 / clamp([COMPLICATION.RANGED_VALUE_MAX] - [COMPLICATION.RANGED_VALUE_MIN], 1, 1000000)"/>'
               f'<Stroke color="#FFB0E8EC" thickness="12" cap="ROUND"/></Arc></PartDraw>' + _tc)
        _gp = _rg.replace(
            "([COMPLICATION.RANGED_VALUE_VALUE] - [COMPLICATION.RANGED_VALUE_MIN]) * 60 / clamp([COMPLICATION.RANGED_VALUE_MAX] - [COMPLICATION.RANGED_VALUE_MIN], 1, 1000000)",
            "clamp([COMPLICATION.GOAL_PROGRESS_VALUE] / clamp([COMPLICATION.GOAL_PROGRESS_TARGET_VALUE], 1, 1000000), 0, 1) * 60",
        )
        lines.append(f'    <ComplicationSlot slotId="{_sid}" x="10" y="10" width="430" height="430" supportedTypes="SHORT_TEXT LONG_TEXT RANGED_VALUE GOAL_PROGRESS">'
                     f'<DefaultProviderPolicy defaultSystemProvider="EMPTY" defaultSystemProviderType="SHORT_TEXT"/>'
                     f'<BoundingArc centerX="215" centerY="215" width="430" height="430" thickness="30" startAngle="{_a0}" endAngle="{_a1}"/>'
                     f'<Complication type="SHORT_TEXT">{_tc}</Complication><Complication type="LONG_TEXT">{_tl}</Complication>'
                     f'<Complication type="RANGED_VALUE">{_rg}</Complication><Complication type="GOAL_PROGRESS">{_gp}</Complication></ComplicationSlot>')
    lines.append('    <AnalogClock x="0" y="0" width="450" height="450">'
                 '<HourHand resource="hour_hand" x="207" y="91" width="36" height="152" pivotX="0.5" pivotY="0.88158"><Variant mode="AMBIENT" target="alpha" value="160"/></HourHand>'
                 '<MinuteHand resource="minute_hand" x="220" y="26" width="10" height="204" pivotX="0.5" pivotY="0.97549"><Variant mode="AMBIENT" target="alpha" value="160"/></MinuteHand>'
                 '<SecondHand resource="second_hand" x="223" y="20" width="4" height="206" pivotX="0.5" pivotY="0.99515"><Variant mode="AMBIENT" target="alpha" value="0"/></SecondHand></AnalogClock>')
    lines.append('    <PartDraw x="220" y="220" width="10" height="10"><Ellipse x="0" y="0" width="10" height="10"><Fill color="#FF00BFDA"/></Ellipse></PartDraw>')
    return ('<?xml version="1.0" encoding="utf-8"?>\n'
            '<!-- Original WFF redraw mirroring stock Analog Arcs (AnalogArcWatchFaceService + ring_indices + jao/izi/jaq); own fonts/artwork. -->\n'
            '<WatchFace width="450" height="450">\n  <Metadata key="CLOCK_TYPE" value="ANALOG"/>\n  <Metadata key="PREVIEW_TIME" value="10:09:36"/>\n'
            '  <Scene backgroundColor="#FF000000">\n' + "\n".join(lines) + '\n  </Scene>\n</WatchFace>\n')

def _wf_concentric():
    lines = ['    <PartImage x="0" y="0" width="450" height="450"><Image resource="bg"/></PartImage>']
    for _q, (_s0, _s1, _ta0, _ta1, _ccw) in enumerate([(15, 70, 27, 57, False), (113, 168, 155, 125, True), (195, 258, 241, 211, True), (285, 348, 301, 331, False)]):
        lines.append("    " + _n2_arc_slot(_q, 48, 355, 4, _s0, _s1, "#FF73665E", "#FFE8E2D9", 19, _ta0, _ta1, _ccw, 22, icon_tint="#FFE8C3A0", weighted=True))
    # minRing
    _mt = ['<Variant mode="AMBIENT" target="alpha" value="140"/>']
    for _m in range(60):
        if _m % 5 == 0: continue
        _a = math.radians(_m * 6); _s, _c = math.sin(_a), -math.cos(_a)
        _mt.append(f'<Line startX="{225 + 141.7 * _s:.1f}" startY="{225 + 141.7 * _c:.1f}" endX="{225 + 151.3 * _s:.1f}" endY="{225 + 151.3 * _c:.1f}"><Stroke color="#99D2CEC8" thickness="3.0"/></Line>')
    for _h in range(12):
        _a = math.radians(_h * 30); _s, _c = math.sin(_a), -math.cos(_a)
        _mt.append(f'<Line startX="{225 + 135.0 * _s:.1f}" startY="{225 + 135.0 * _c:.1f}" endX="{225 + 151.3 * _s:.1f}" endY="{225 + 151.3 * _c:.1f}"><Stroke color="#99D2CEC8" thickness="4.5"/></Line>')
    _mn = []
    for _h in range(12):
        _a = math.radians(-_h * 30)
        _nx = int(round(225 + 114.5 * math.cos(_a))) - 18; _ny = int(round(225 + 114.5 * math.sin(_a))) - 12
        _mn.append(f'<PartText x="{_nx}" y="{_ny}" width="36" height="24" pivotX="0.5" pivotY="0.5"><Variant mode="AMBIENT" target="alpha" value="150"/><Transform target="angle" value="0 - ([MINUTE] * 6 + [SECOND] / 10)"/><Text align="CENTER"><Font family="facefont" size="20" weight="BOLD" color="#FFF3EDE3">{_h * 5:02d}</Font></Text></PartText>')
    lines.append(f'    <Group id="minRing" name="minRing" x="0" y="0" width="450" height="450" pivotX="0.5" pivotY="0.5"><Transform target="angle" value="[MINUTE] * 6 + [SECOND] / 10"/><PartDraw x="0" y="0" width="450" height="450">{"".join(_mt)}</PartDraw>{"".join(_mn)}</Group>')
    # secRing
    _st = ['<Variant mode="AMBIENT" target="alpha" value="140"/>']
    for _m in range(60):
        if _m % 5 == 0: continue
        _a = math.radians(_m * 6); _s, _c = math.sin(_a), -math.cos(_a)
        _st.append(f'<Line startX="{225 + 213.3 * _s:.1f}" startY="{225 + 213.3 * _c:.1f}" endX="{225 + 223.6 * _s:.1f}" endY="{225 + 223.6 * _c:.1f}"><Stroke color="#99D2CEC8" thickness="3.2"/></Line>')
    _sn = []
    for _h in range(12):
        _a = math.radians(-_h * 30)
        _nx = int(round(225 + 212 * math.cos(_a))) - 18; _ny = int(round(225 + 212 * math.sin(_a))) - 12
        _sn.append(f'<PartText x="{_nx}" y="{_ny}" width="36" height="24" pivotX="0.5" pivotY="0.5"><Variant mode="AMBIENT" target="alpha" value="0"/><Transform target="angle" value="0 - ([SECOND] * 6)"/><Text align="CENTER"><Font family="facefont" size="20" weight="BOLD" color="#FFF3EDE3">{_h * 5:02d}</Font></Text></PartText>')
    lines.append(f'    <Group id="secRing" name="secRing" x="0" y="0" width="450" height="450" pivotX="0.5" pivotY="0.5"><Transform target="angle" value="[SECOND] * 6"/><PartDraw x="0" y="0" width="450" height="450">{"".join(_st)}</PartDraw>{"".join(_sn)}</Group>')
    lines.append("    " + dclock("hh", 118, 157, 200, 134, 112, "#FFF3EDE3", weight="MEDIUM", ambient=True))
    lines.append('    <PartDraw x="298" y="185" width="56" height="80"><RoundRectangle x="0" y="0" width="56" height="80" cornerRadiusX="16" cornerRadiusY="30"><Fill color="#FF000000"/></RoundRectangle></PartDraw>')
    lines.append("    " + dclock("mm", 288, 194, 71, 60, 36, "#FFF3EDE3", weight="BOLD", ambient=True))
    lines.append('    <PartDraw x="285" y="185" width="165" height="80"><RoundRectangle x="0" y="0" width="210" height="80" cornerRadiusX="40" cornerRadiusY="40"><Stroke color="#80D2CEC8" thickness="4"/></RoundRectangle></PartDraw>')
    return ('<?xml version="1.0" encoding="utf-8"?>\n'
            '<!-- Original WFF redraw mirroring stock Concentric 2.0 (Koru concentric20/main.view + symbols/*); own fonts/artwork. -->\n'
            '<WatchFace width="450" height="450">\n  <Metadata key="CLOCK_TYPE" value="DIGITAL"/>\n  <Metadata key="PREVIEW_TIME" value="10:09:36"/>\n'
            '  <Scene backgroundColor="#FF000000">\n' + "\n".join(lines) + '\n  </Scene>\n</WatchFace>\n')

def _wf_modular():
    lines = [
        '    <PartImage x="0" y="0" width="450" height="450"><Image resource="bg"/></PartImage>',
        "    " + dclock("hh:mm", 1, 100, 450, 143, 131, "#FFEBF1FF", weight="MEDIUM", ambient=True),
        '    <PartDraw x="231" y="52" width="48" height="38"><Variant mode="AMBIENT" target="alpha" value="0"/><RoundRectangle x="0" y="0" width="48" height="38" cornerRadiusX="8" cornerRadiusY="8"><Fill color="#4DCCD1DD"/></RoundRectangle></PartDraw>',
        "    " + _parttext(139, 50, 84, 38, 27, "#FFCCD1DD", "%s", ["[DAY_OF_WEEK_S]"], align="END"),
        "    " + _parttext(231, 50, 48, 38, 27, "#FFCCD1DD", "%s", ["[DAY_Z]"]),
    ]
    for _sid, _x, _y in [("bulb7", 64, 245), ("bulb8", 178, 300), ("bulb9", 293, 245)]:
        lines.append("    " + _n2_bulb_slot(_sid, _x, _y, 94, "#FF2B2E36", "#FFCCD1DD", "#FFEBF1FF", "#FFEBF1FF", 11))
    _mcols = ["#FF66E58A", "#FFFF6E6E", "#FF66E58A", "#FFFFE664"]
    for _q, (_s0, _s1, _ta0, _ta1, _ccw) in enumerate([(15, 75, 30, 60, False), (105, 165, 150, 120, True), (195, 255, 240, 210, True), (285, 345, 300, 330, False)]):
        lines.append("    " + _n2_arc_slot(_q, 9, 432, 11, _s0, _s1, _mcols[_q], "#FFEBF1FF", 22, _ta0, _ta1, _ccw, 24))
    return ('<?xml version="1.0" encoding="utf-8"?>\n'
            '<!-- Original WFF redraw mirroring stock Modular default_arcs (Koru modular/main.view + symbols/*); own fonts/artwork. -->\n'
            '<WatchFace width="450" height="450">\n  <Metadata key="CLOCK_TYPE" value="DIGITAL"/>\n  <Metadata key="PREVIEW_TIME" value="10:09:36"/>\n'
            '  <Scene backgroundColor="#FF000000">\n' + "\n".join(lines) + '\n  </Scene>\n</WatchFace>\n')

def _wf_reveal():
    _stacked = (dclock("hh", 144, 184, 84, 62, 48, "#FFF2F8FF", ambient=True)
                + dclock("mm", 144, 240, 84, 62, 48, "#FFF2F8FF", ambient=True)
                + '<PartDraw x="240" y="189" width="64" height="105"><Variant mode="AMBIENT" target="alpha" value="0"/><RoundRectangle x="0" y="0" width="64" height="105" cornerRadiusX="32" cornerRadiusY="32"><Fill color="#4DAECEFF"/></RoundRectangle></PartDraw>'
                + _parttext(240, 222, 64, 40, 30, "#FFAECEFF", "%s", ["[SECOND_Z]"], ambient=0))
    _linear = (dclock("hh:mm", 25, 177, 400, 86, 75, "#FFF2F8FF", weight="MEDIUM", ambient=True)
               + '<PartDraw x="191" y="271" width="64" height="34"><Variant mode="AMBIENT" target="alpha" value="0"/><RoundRectangle x="0" y="0" width="64" height="34" cornerRadiusX="17" cornerRadiusY="17"><Fill color="#4DAECEFF"/></RoundRectangle></PartDraw>'
               + _parttext(191, 271, 64, 34, 22, "#FFAECEFF", "%s", ["[SECOND_Z]"], ambient=0))
    lines = [
        '    <PartImage x="0" y="0" width="450" height="450"><Image resource="bg"/></PartImage>',
        '    <PartDraw x="124" y="130" width="203" height="190"><RoundRectangle x="0" y="0" width="203" height="190" cornerRadiusX="47" cornerRadiusY="47"><Fill color="#FF1C1F23"/></RoundRectangle></PartDraw>',
        '    <PartDraw x="232" y="145" width="41" height="30"><Variant mode="AMBIENT" target="alpha" value="0"/><RoundRectangle x="0" y="0" width="41" height="30" cornerRadiusX="8" cornerRadiusY="8"><Fill color="#4DCACEDA"/></RoundRectangle></PartDraw>',
        "    " + _parttext(160, 144, 66, 30, 22, "#FFCACEDA", "%s", ["[DAY_OF_WEEK_S]"], align="END"),
        "    " + _parttext(232, 144, 41, 30, 22, "#FFCACEDA", "%s", ["[DAY_Z]"]),
        f'    <Condition><Expressions><Expression name="isStacked">[CONFIGURATION.layout.0] == \'stacked\'</Expression></Expressions><Compare expression="isStacked">{_stacked}</Compare><Default>{_linear}</Default></Condition>',
    ]
    for _sid, _x, _y, _dpt in [("bulb0", 11, 178, "SHORT_TEXT"), ("bulb1", 101, 326, "SHORT_TEXT"), ("bulb2", 259, 326, "MONOCHROMATIC_IMAGE"), ("bulb3", 345, 178, "SHORT_TEXT"), ("bulb4", 259, 30, "SHORT_TEXT"), ("bulb5", 101, 30, "SHORT_TEXT")]:
        lines.append("    " + _n2_bulb_slot(_sid, _x, _y, 94, "#FF2B2E36", "#FFCACEDA", "#FFF2F8FF", "#FFAECEFF", 11, _dpt))
    return ('<?xml version="1.0" encoding="utf-8"?>\n'
            '<!-- Original WFF redraw mirroring stock Reveal (Koru reveal/main.view + symbols/*); own fonts/artwork. -->\n'
            '<WatchFace width="450" height="450">\n  <Metadata key="CLOCK_TYPE" value="DIGITAL"/>\n  <Metadata key="PREVIEW_TIME" value="10:09:36"/>\n'
            '  <UserConfigurations>\n    <ListConfiguration id="layout" displayName="Layout" defaultValue="linear">\n'
            '      <ListOption id="linear" displayName="Linear"/>\n      <ListOption id="stacked" displayName="Stacked"/>\n'
            '    </ListConfiguration>\n  </UserConfigurations>\n'
            '  <Scene backgroundColor="#FF000000">\n' + "\n".join(lines) + '\n  </Scene>\n</WatchFace>\n')

_WEAVE_TUBES = [
    (2.6, 228.38, 18.02, 225.38, 5.5, '354023'), (6.1, 256.4, 19.6, 252.3, 5.4, '364125'), (5.12, 198.0, 21.62, 198.0, 6.7, '374422'), (7.7, 220.6, 25.1, 220.0, 6.6, '43522B'), (12.62, 285.18, 23.92, 280.1, 5.3, '353F27'),
    (10.7, 249.6, 25.92, 246.3, 6.5, '46542F'), (9.9, 169.7, 29.5, 171.1, 6.8, '384720'), (10.98, 190.9, 30.3, 191.6, 6.7, '47582A'), (16.1, 279.1, 28.9, 273.98, 5.3, '434F30'), (15.5, 148.38, 31.32, 149.78, 5.7, '313F1B'),
    (15.5, 215.3, 35.6, 215.0, 6.6, '5D733B'), (18.08, 244.52, 36.3, 242.98, 6.5, '617641'), (18.6, 162.9, 37.2, 166.2, 8.0, '485C28'), (22.4, 311.0, 33.9, 304.6, 5.2, '38412A'), (23.6, 274.9, 38.2, 270.7, 6.4, '5E7043'),
    (21.3, 141.08, 41.5, 143.9, 6.9, '3B4C1F'), (21.22, 185.8, 42.1, 188.7, 7.9, '627B39'), (26.9, 305.98, 38.7, 299.68, 6.3, '485436'), (29.2, 243.1, 47.7, 242.5, 7.6, '758E4D'), (27.6, 212.8, 49.3, 214.7, 7.8, '748F47'),
    (30.3, 157.9, 50.2, 163.6, 9.2, '638036'), (34.5, 303.78, 47.98, 298.08, 6.3, '627249'), (31.6, 118.8, 50.9, 121.2, 7.0, '37481B'), (33.0, 273.55, 50.4, 270.2, 6.42, '738A51'), (37.58, 335.92, 46.8, 328.8, 5.1, '3B432F'),
    (32.2, 135.1, 53.98, 140.1, 8.1, '536C2A'), (34.08, 183.2, 55.92, 189.0, 7.9, '759443'), (43.0, 333.1, 53.6, 325.94, 5.18, '4E5A3D'), (42.6, 99.28, 62.4, 101.38, 7.1, '334418'), (41.8, 213.6, 63.5, 217.1, 7.8, '7F9E4D'),
    (46.0, 304.7, 60.82, 299.0, 6.3, '768A57'), (43.52, 244.5, 63.4, 244.88, 7.7, '809D54'), (42.9, 113.26, 64.0, 117.36, 8.24, '4C6424'), (44.26, 156.3, 66.4, 164.8, 9.22, '75983D'), (48.02, 275.3, 65.8, 273.1, 7.5, '809959'),
    (46.6, 131.6, 69.1, 140.3, 8.2, '6C8E34'), (53.8, 332.7, 63.8, 326.4, 6.2, '687751'), (55.5, 359.92, 62.6, 352.6, 5.1, '3B4331'), (51.08, 185.0, 72.68, 192.82, 9.1, '80A248'), (55.5, 93.82, 75.72, 97.4, 8.3, '465D1F'),
    (63.4, 359.22, 71.6, 351.42, 5.1, '515B42'), (61.7, 307.7, 77.1, 303.6, 7.4, '829860'), (58.2, 110.5, 80.5, 118.2, 9.5, '678A2E'), (59.48, 80.1, 81.18, 81.18, 7.1, '354717'), (62.32, 249.12, 82.0, 251.5, 7.7, '87A458'),
    (62.1, 218.08, 82.3, 223.48, 8.9, '86A651'), (66.9, 335.64, 79.3, 329.0, 6.18, '798C5F'), (61.82, 157.6, 85.38, 170.1, 9.3, '7FA541'), (72.0, 383.6, 76.4, 376.2, 4.0, '32372A'), (65.7, 280.72, 84.7, 279.42, 7.5, '87A15F'),
    (64.95, 132.2, 86.9, 143.4, 9.4, '79A039'), (74.98, 362.1, 84.4, 354.2, 5.1, '667354'), (78.6, 382.8, 84.04, 374.7, 3.98, '3E4534'), (71.3, 91.1, 92.8, 97.3, 8.4, '618428'), (71.9, 190.5, 93.1, 199.96, 10.22, '85A94A'),
    (74.4, 76.0, 98.1, 77.7, 8.4, '4B651F'), (76.5, 111.1, 99.7, 121.4, 9.6, '77A032'), (80.8, 314.08, 97.32, 310.28, 7.3, '889F66'), (86.3, 384.5, 92.8, 375.9, 4.0, '4A533F'), (84.8, 341.74, 98.5, 335.6, 6.18, '839668'),
    (82.44, 63.5, 101.3, 62.2, 7.16, '384B18'), (83.3, 225.72, 105.18, 233.7, 8.9, '88A954'), (84.3, 257.9, 105.08, 261.52, 8.7, '8AA75C'), (84.8, 164.36, 106.4, 177.8, 10.44, '84AB44'), (91.62, 366.42, 101.5, 359.22, 6.1, '778662'),
    (85.5, 135.9, 108.6, 150.9, 9.4, '80AA3C'), (96.2, 401.68, 98.68, 394.78, 3.9, '33382D'), (88.12, 289.08, 106.9, 289.42, 7.5, '8BA563'), (90.58, 91.38, 113.78, 99.8, 9.7, '729D2B'), (100.5, 387.9, 107.7, 379.9, 5.0, '5E6851'),
    (93.1, 75.2, 116.9, 78.5, 8.4, '668A29'), (96.0, 51.6, 114.0, 47.8, 5.9, '324217'), (95.9, 199.2, 116.9, 211.4, 10.2, '86AA4D'), (99.4, 61.08, 120.0, 60.8, 8.3, '516C23'), (99.0, 115.7, 121.4, 128.1, 10.8, '7EAA36'),
    (103.72, 324.08, 121.32, 320.92, 7.3, '8CA36B'), (106.9, 350.0, 120.88, 344.7, 7.1, '899C6E'), (113.7, 408.92, 117.82, 400.58, 3.9, '3D4336'), (112.2, 373.4, 122.6, 367.2, 6.0, '808F6B'), (109.3, 269.4, 130.66, 274.3, 8.62, '8BA860'),
    (109.5, 237.48, 130.52, 246.8, 9.9, '89A958'), (109.52, 173.3, 131.4, 190.4, 10.3, '85AC48'), (110.62, 144.88, 132.2, 161.7, 10.5, '83AC40'), (113.3, 300.72, 131.8, 301.72, 8.5, '8DA667'), (118.7, 394.1, 126.9, 385.9, 4.9, '6D785E'),
    (113.7, 48.48, 131.92, 45.28, 7.1, '42581F'), (112.86, 97.4, 136.5, 107.0, 9.62, '7CA834'), (118.88, 39.68, 134.28, 33.48, 5.9, '314118'), (115.8, 78.1, 139.2, 83.1, 9.6, '769F32'), (119.88, 62.18, 141.7, 62.5, 8.3, '6A8E30'),
    (123.3, 211.6, 142.9, 225.3, 11.2, '88AA52'), (123.96, 123.96, 147.0, 139.5, 10.62, '82AD3D'), (134.3, 424.92, 137.08, 417.42, 2.9, '32362E'), (129.6, 335.5, 146.0, 333.8, 8.2, '8FA370'), (135.48, 413.28, 140.6, 405.6, 4.9, '505647'),
    (132.28, 361.08, 146.2, 356.58, 7.1, '8C9E73'), (135.5, 382.3, 145.7, 376.2, 6.0, '859371'), (134.6, 50.1, 154.1, 47.4, 7.0, '61802F'), (137.74, 38.6, 154.8, 32.7, 6.96, '435822'), (137.6, 252.0, 158.6, 262.7, 9.8, '8BA85D'),
    (138.2, 186.7, 158.02, 205.2, 11.3, '87AB4E'), (138.38, 283.92, 158.8, 289.78, 8.5, '8DA765'), (138.4, 156.4, 158.8, 175.5, 10.4, '85AC46'), (144.58, 401.0, 153.58, 393.98, 4.9, '778369'), (140.42, 314.78, 159.6, 316.1, 8.3, '8FA56C'),
    (143.7, 30.2, 156.3, 22.3, 5.8, '32401A'), (139.7, 106.1, 162.1, 117.0, 10.6, '82AC3D'), (140.9, 84.7, 164.7, 91.5, 9.4, '7FA93B'), (151.72, 428.3, 154.8, 421.08, 2.9, '383C33'), (143.3, 66.7, 166.1, 68.3, 8.2, '799F3A'),
    (157.3, 420.3, 162.86, 413.2, 4.84, '555B4D'), (152.5, 226.8, 172.4, 242.9, 11.0, '8AA959'), (153.0, 136.3, 174.2, 152.9, 11.6, '85AC45'), (159.1, 372.3, 172.8, 368.4, 7.0, '8E9E78'), (158.02, 349.3, 173.9, 348.2, 8.1, '90A375'),
    (162.9, 394.08, 173.8, 387.78, 5.9, '869375'), (159.02, 54.3, 178.5, 52.58, 8.1, '74963C'), (166.3, 411.3, 175.0, 404.3, 5.8, '747E68'), (161.6, 41.52, 179.6, 35.32, 6.9, '617D34'), (165.6, 31.2, 179.38, 23.22, 5.7, '455825'),
    (167.64, 23.5, 178.2, 14.0, 4.56, '313F1B'), (173.6, 434.3, 177.0, 426.3, 3.8, '3A3E36'), (168.3, 268.54, 187.9, 279.9, 9.58, '8CA764'), (169.2, 202.7, 187.1, 223.3, 11.1, '89A955'), (169.28, 172.1, 187.0, 192.4, 11.3, '87AA4F'),
    (169.3, 300.4, 187.9, 306.1, 9.4, '8EA66B'), (167.4, 118.2, 190.7, 131.14, 10.36, '85AC46'), (170.6, 330.0, 189.0, 331.9, 8.2, '90A472'), (168.56, 95.65, 191.4, 103.1, 10.42, '84AB44'), (169.8, 75.52, 192.1, 78.22, 9.3, '81A743'),
    (182.1, 428.0, 188.2, 420.4, 4.8, '52574C'), (184.1, 17.6, 190.88, 8.62, 4.5, '2D391A'), (184.2, 244.6, 202.7, 260.7, 10.8, '8CA761'), (183.9, 152.3, 203.3, 169.22, 11.3, '87AB4E'), (188.9, 386.28, 202.0, 382.5, 6.9, '8D9B7C'),
    (187.3, 363.25, 203.6, 362.4, 7.98, '91A17A'), (185.8, 62.8, 206.0, 61.0, 8.0, '7FA246'), (190.8, 405.3, 202.4, 399.1, 5.8, '838E76'), (188.5, 47.4, 205.25, 42.6, 7.98, '749341'), (190.5, 34.8, 204.3, 27.1, 6.8, '5E7736'),
    (193.58, 419.9, 202.0, 413.1, 5.7, '6F7766'), (193.4, 25.1, 204.1, 16.1, 5.6, '415226'), (197.84, 439.3, 201.5, 432.6, 3.78, '373B34'), (201.4, 220.8, 217.1, 241.6, 10.8, '8BA85E'), (200.1, 286.3, 218.5, 297.8, 9.4, '8EA66C'),
    (201.2, 189.4, 217.4, 210.9, 11.0, '89A958'), (200.2, 317.0, 218.8, 323.35, 9.22, '90A473'), (200.9, 345.55, 218.5, 347.7, 8.02, '91A379'), (199.0, 134.3, 221.0, 147.0, 10.2, '87AA4F'), (199.1, 109.7, 220.9, 117.2, 10.2, '87AB4D'),
    (198.62, 87.88, 221.42, 90.28, 9.1, '86A94C'), (207.22, 434.5, 213.22, 427.08, 4.7, '474C43'), (208.0, 18.8, 215.72, 9.3, 4.5, '344120'), (220.78, 14.62, 225.5, 5.0, 3.3, '2D381D'), (223.2, 443.0, 226.8, 436.4, 3.8, '333631'),
    (220.88, 427.92, 229.1, 421.5, 4.7, '5E6359'), (219.8, 414.32, 230.2, 408.8, 5.7, '7C8472'), (218.7, 397.7, 231.3, 394.1, 6.8, '8A957D'), (217.2, 377.1, 232.8, 376.6, 6.8, '919E7F'), (216.5, 263.5, 233.5, 279.3, 10.5, '8EA669'),
    (214.8, 170.2, 235.2, 187.9, 11.0, '89A957'), (215.28, 74.62, 234.7, 72.6, 7.9, '85A64F'), (216.26, 56.9, 233.7, 51.9, 7.82, '7E9D4C'), (217.78, 42.5, 232.22, 34.42, 6.7, '708C45'), (219.3, 30.6, 230.74, 21.0, 5.58, '566B35'),
    (234.1, 438.74, 239.4, 432.2, 3.78, '3B3E38'), (234.8, 23.8, 243.3, 13.7, 4.4, '404E29'), (231.6, 359.92, 248.38, 361.98, 7.9, '92A17F'), (229.0, 125.6, 251.0, 133.2, 10.0, '89A956'), (229.08, 102.0, 250.9, 104.3, 8.9, '88A954'),
    (231.2, 333.4, 249.8, 339.8, 8.0, '92A37A'), (231.8, 304.2, 249.2, 315.1, 9.2, '91A474'), (233.7, 239.9, 248.2, 259.84, 10.56, '8DA667'), (233.22, 208.7, 248.62, 229.08, 10.7, '8CA762'), (230.5, 152.2, 251.4, 164.7, 11.0, '8AA958'),
    (248.0, 18.8, 252.6, 9.34, 4.38, '333E22'), (247.3, 432.7, 255.22, 426.08, 4.7, '494D45'), (247.6, 421.5, 256.8, 416.6, 5.6, '696F64'), (246.6, 38.0, 257.8, 28.6, 6.6, '667C43'), (247.1, 407.1, 259.16, 403.6, 6.64, '818979'),
    (245.8, 52.3, 260.9, 43.9, 6.6, '7A954F'), (246.62, 388.62, 261.5, 387.6, 6.7, '8D9881'), (245.6, 67.88, 262.52, 63.4, 7.7, '84A155'), (244.5, 87.58, 264.52, 85.8, 7.7, '88A757'), (248.52, 282.4, 264.3, 296.1, 10.3, '90A472'),
    (247.08, 188.88, 266.4, 205.7, 10.7, '8CA761'), (259.0, 440.5, 263.7, 434.7, 3.8, '32342F'), (261.2, 31.3, 269.4, 21.2, 5.4, '4D5D34'), (261.1, 372.32, 276.12, 373.92, 7.7, '919D83'), (261.6, 347.7, 278.4, 353.5, 7.8, '93A181'),
    (259.5, 118.1, 280.5, 119.98, 8.7, '8BA85D'), (263.0, 320.6, 278.84, 330.1, 8.96, '93A37C'), (264.2, 258.8, 279.5, 276.48, 10.3, '90A571'), (264.1, 227.9, 279.6, 246.5, 10.5, '8EA66B'), (261.82, 170.72, 281.92, 181.8, 9.7, '8CA762'),
    (261.4, 142.8, 282.4, 149.7, 9.7, '8BA85F'), (271.6, 435.42, 278.72, 429.42, 4.7, '363933'), (273.1, 24.8, 278.1, 14.6, 4.3, '354025'), (273.0, 425.5, 282.0, 420.5, 5.6, '4D5149'), (274.0, 413.2, 284.8, 409.9, 6.6, '6E7469'),
    (273.7, 47.3, 285.04, 37.1, 5.38, '6D824B'), (273.6, 397.0, 287.0, 396.1, 6.6, '848C7C'), (273.98, 63.1, 288.52, 55.0, 6.5, '7E9857'), (275.1, 81.32, 291.1, 76.18, 7.5, '87A25D'), (274.48, 102.4, 293.58, 100.1, 7.5, '8AA65F'),
    (278.4, 298.9, 294.6, 311.9, 9.0, '92A37B'), (279.3, 207.8, 296.3, 221.6, 10.5, '8EA66B'), (286.18, 37.8, 293.18, 28.78, 5.3, '505F39'), (288.6, 381.9, 302.04, 383.1, 7.56, '8B9482'), (294.4, 29.9, 298.1, 20.7, 4.2, '353F27'),
    (290.5, 359.7, 305.8, 364.1, 7.7, '919C85'), (291.8, 334.6, 306.4, 342.3, 8.8, '93A083'), (295.5, 427.2, 304.52, 422.2, 4.7, '363934'), (290.6, 133.4, 309.4, 134.72, 8.5, '8CA665'), (290.78, 160.4, 311.08, 165.8, 9.5, '8DA668'),
    (293.9, 277.0, 308.5, 290.6, 10.0, '92A379'), (294.4, 246.7, 309.3, 261.0, 10.2, '90A474'), (292.2, 188.2, 311.6, 198.1, 9.4, '8EA66B'), (297.5, 416.2, 308.1, 412.5, 5.6, '4E524B'), (299.3, 56.3, 309.1, 46.82, 5.3, '6F8250'),
    (300.0, 401.84, 311.2, 400.7, 6.56, '70766B'), (302.08, 73.7, 314.78, 65.98, 6.3, '80975D'), (303.2, 94.0, 318.4, 88.8, 7.4, '88A064'), (309.0, 45.2, 314.92, 35.9, 5.3, '4C5938'), (303.7, 116.7, 320.7, 114.0, 7.4, '8CA567'),
    (313.08, 33.82, 315.0, 28.02, 3.1, '333B26'), (306.9, 313.4, 322.2, 324.1, 8.8, '93A182'), (308.4, 225.6, 325.35, 237.5, 10.2, '90A474'), (312.7, 387.3, 325.8, 388.0, 6.6, '7B8276'), (316.0, 367.9, 330.0, 370.9, 7.6, '8A9282'),
    (318.62, 415.3, 328.3, 411.6, 4.7, '393C36'), (317.7, 344.4, 332.9, 351.2, 7.6, '919B85'), (321.16, 403.0, 333.2, 401.3, 5.64, '50544C'), (318.2, 147.8, 336.1, 148.42, 8.3, '8EA56D'), (322.6, 64.3, 331.75, 54.8, 5.2, '68794F'),
    (321.1, 290.9, 336.0, 302.5, 8.8, '93A181'), (321.9, 261.8, 337.15, 274.1, 9.98, '92A37C'), (321.2, 204.0, 338.84, 212.24, 9.16, '90A474'), (320.3, 176.06, 339.7, 180.2, 8.22, '90A571'), (327.8, 51.0, 333.14, 41.8, 4.18, '424D33'),
    (327.35, 83.4, 338.3, 76.0, 6.2, '7D9160'), (328.96, 105.3, 343.2, 99.6, 6.22, '889D69'), (330.3, 129.1, 346.5, 125.9, 7.2, '8CA26D'), (332.4, 324.1, 347.1, 332.3, 8.6, '929D86'), (334.2, 389.34, 346.4, 389.34, 6.56, '5E6359'),
    (336.1, 239.9, 352.0, 249.5, 9.0, '92A27B'), (342.02, 53.88, 346.08, 45.48, 4.1, '38402C'), (338.1, 371.9, 351.9, 374.34, 6.56, '787E72'), (340.02, 401.7, 351.9, 398.92, 4.7, '393C36'), (342.08, 70.38, 349.9, 61.68, 5.1, '5C6A49'),
    (341.5, 351.48, 354.8, 356.3, 7.5, '888F81'), (344.0, 160.3, 361.02, 160.3, 7.1, '8FA273'), (350.9, 55.2, 354.1, 47.9, 3.1, '313828'), (345.82, 301.5, 360.1, 310.72, 8.7, '929E85'), (348.72, 90.6, 358.1, 83.78, 6.1, '76875E'),
    (346.5, 274.0, 362.3, 283.8, 7.8, '93A082'), (347.1, 217.3, 363.5, 223.3, 9.0, '92A27B'), (346.0, 188.8, 364.7, 191.8, 8.1, '91A378'), (352.5, 387.5, 363.7, 386.9, 5.6, '41453E'), (352.02, 114.68, 364.22, 108.4, 6.1, '84966A'),
    (357.22, 73.82, 363.72, 65.88, 5.1, '4A533B'), (353.8, 139.5, 368.1, 136.2, 7.1, '8B9D71'), (354.78, 330.48, 369.3, 337.58, 7.5, '8A9282'), (357.7, 372.6, 369.8, 373.7, 6.6, '585C54'), (360.0, 251.4, 375.0, 258.6, 8.8, '92A081'),
    (361.2, 354.3, 374.7, 358.2, 6.6, '72786D'), (365.22, 96.38, 374.52, 88.3, 5.1, '687555'), (367.35, 75.3, 373.26, 67.2, 4.02, '3A4230'), (367.2, 308.5, 380.92, 315.5, 8.5, '8B9482'), (367.4, 170.2, 382.6, 169.2, 7.0, '8D9D77'),
    (369.3, 282.32, 383.4, 289.52, 7.7, '8F9A83'), (371.4, 120.5, 382.1, 114.6, 6.0, '7B8A67'), (369.7, 226.6, 385.9, 230.9, 7.8, '919F7F'), (369.8, 198.98, 385.78, 200.38, 7.9, '909F7C'), (373.6, 369.7, 384.8, 369.9, 5.6, '3D413B'),
    (374.3, 146.2, 386.95, 142.6, 6.98, '869671'), (374.22, 333.8, 387.5, 338.4, 7.5, '787E72'), (378.7, 98.6, 386.3, 90.7, 5.0, '515B44'), (377.95, 352.7, 390.8, 355.2, 6.58, '52574F'), (380.7, 258.72, 395.58, 264.42, 7.7, '8E9981'),
    (386.95, 98.3, 394.0, 90.2, 3.98, '3E4535'), (386.3, 123.5, 396.5, 117.4, 6.0, '6A755A'), (385.5, 311.5, 398.7, 316.58, 7.5, '7C8376'), (386.0, 176.28, 399.6, 174.38, 6.9, '879576'), (387.6, 286.4, 401.8, 292.1, 7.6, '858D7D'),
    (388.6, 233.1, 404.5, 235.64, 6.76, '8B967E'), (388.86, 205.0, 404.3, 205.6, 6.82, '8A967B'), (390.58, 150.2, 402.58, 146.08, 5.9, '7A876A'), (390.1, 332.2, 403.5, 336.3, 6.6, '585D54'), (391.66, 348.8, 403.8, 349.6, 5.64, '3C3F39'),
    (397.0, 123.88, 406.4, 117.1, 4.9, '505846'), (397.4, 261.8, 412.6, 265.0, 7.6, '828B7A'), (400.6, 310.4, 413.2, 314.0, 6.6, '5F655B'), (402.8, 121.4, 410.92, 114.82, 4.9, '3F4638'), (402.7, 179.3, 414.8, 176.96, 6.84, '7A846D'),
    (403.58, 151.48, 413.92, 146.68, 5.9, '666F5A'), (403.25, 328.4, 415.2, 330.7, 6.58, '3F423C'), (403.8, 287.4, 416.5, 291.0, 5.6, '70766B'), (404.72, 235.8, 420.32, 236.7, 6.7, '7E8775'), (405.02, 207.7, 420.0, 206.7, 6.7, '7D8672'),
    (411.9, 149.0, 420.6, 143.5, 5.8, '4D5445'), (412.14, 306.34, 424.1, 308.7, 6.56, '454841'), (412.5, 261.7, 425.6, 263.3, 6.6, '6C7267'), (413.3, 178.84, 424.9, 175.5, 5.78, '646C5B'), (417.1, 145.05, 424.7, 139.9, 4.82, '3C4136'),
    (415.3, 284.3, 428.2, 286.8, 5.6, '52574F'), (416.0, 206.98, 429.6, 205.5, 5.7, '697061'), (417.52, 234.22, 431.9, 234.5, 5.7, '666C60'), (421.4, 175.2, 431.7, 171.7, 4.8, '4A5044'), (422.84, 258.2, 435.9, 259.3, 6.56, '4F534B'),
    (425.4, 278.85, 436.6, 279.9, 5.62, '3D403A'), (426.7, 168.8, 435.8, 164.94, 4.78, '393D35'), (426.5, 202.48, 437.92, 200.7, 5.7, '4A4F45'), (427.9, 229.9, 440.2, 229.5, 5.6, '494D45'), (431.26, 252.1, 442.5, 252.3, 5.62, '3C403A'),
    (431.8, 196.38, 442.0, 193.62, 4.7, '3B3E37'), (433.62, 223.78, 443.9, 222.48, 4.7, '3C3F39'),
]

def _wf_adventure():
    spec = SPEC["adventure"]
    _ticks = ['<Variant mode="AMBIENT" target="alpha" value="140" />']
    for _i in range(120):
        _deg = _i * 3; _a = math.radians(_deg); _s, _c = math.sin(_a), -math.cos(_a)
        if _deg % 90 == 0: _r0, _r1, _col, _th = 207.0, 222.0, "#FFE4E4E4", "2.6"
        elif _deg % 30 == 0: _r0, _r1, _col, _th = 210.0, 222.0, "#FFE4E4E4", "2.2"
        else: _r0, _r1, _col, _th = 213.0, 222.0, "#FFBCBCBC", "1.8"
        _ticks.append(f'<Line startX="{225 + _r0 * _s:.1f}" startY="{225 + _r0 * _c:.1f}" endX="{225 + _r1 * _s:.1f}" endY="{225 + _r1 * _c:.1f}"><Stroke color="{_col}" thickness="{_th}" cap="ROUND" /></Line>')
    _frame = ('<PartDraw x="0" y="0" width="450" height="450"><Variant mode="AMBIENT" target="alpha" value="140" />'
              '<Ellipse x="49.5" y="49.5" width="351" height="351"><Stroke color="#FF424242" thickness="2.0" /></Ellipse>'
              '<Line startX="50" startY="225" endX="400" endY="225"><Stroke color="#FF424242" thickness="2.0" /></Line>'
              '<Line startX="225" startY="240" endX="225" endY="384"><Stroke color="#FF424242" thickness="2.0" /></Line>'
              '<Ellipse x="411.5" y="219.5" width="11" height="11"><Fill color="#FFE4E4E4" /></Ellipse>'
              '<Ellipse x="219.5" y="411.5" width="11" height="11"><Fill color="#FFE4E4E4" /></Ellipse>'
              '<Ellipse x="27.5" y="219.5" width="11" height="11"><Fill color="#FFE4E4E4" /></Ellipse>'
              + "".join(f'<Ellipse x="{_x}" y="{_y}" width="10" height="10"><Fill color="#FF444444" /></Ellipse>'
                        for _x, _y in [("188.3","30.6"),("251.7","30.6"),("409.4","188.3"),("409.4","251.7"),("251.7","409.4"),("188.3","409.4"),("30.6","251.7"),("30.6","188.3")])
              + '</PartDraw>')
    _pills = ('<PartDraw x="0" y="0" width="450" height="450"><Variant mode="AMBIENT" target="alpha" value="150" />'
              '<RoundRectangle x="206" y="71" width="38" height="27" cornerRadiusX="7" cornerRadiusY="7"><Fill color="#FFB8B8B8" /></RoundRectangle>'
              '<RoundRectangle x="58" y="211" width="59" height="28" cornerRadiusX="7" cornerRadiusY="7"><Fill color="#FF444444" /></RoundRectangle>'
              '<RoundRectangle x="133" y="210" width="162" height="30" cornerRadiusX="7" cornerRadiusY="7"><Fill color="#FF444444" /></RoundRectangle>'
              '<RoundRectangle x="310" y="211" width="80" height="28" cornerRadiusX="7" cornerRadiusY="7"><Fill color="#FF444444" /></RoundRectangle></PartDraw>')
    _txts = ('<PartText x="206" y="71" width="38" height="27"><Variant mode="AMBIENT" target="alpha" value="200" /><Text align="CENTER"><Font family="facefont" size="18" weight="BOLD" color="#FF000000"><Template>%s<Parameter expression="[AMPM_STRING_SHORT]" /></Template></Font></Text></PartText>'
             '<DigitalClock x="0" y="0" width="450" height="450"><TimeText format="hh:mm" hourFormat="SYNC_TO_DEVICE" align="CENTER" x="65" y="109" width="320" height="90"><Font family="clockfont" size="87" weight="NORMAL" color="[CONFIGURATION.themeColor.0]" /></TimeText></DigitalClock>'
             '<PartText x="58" y="211" width="59" height="28"><Variant mode="AMBIENT" target="alpha" value="200" /><Text align="CENTER"><Font family="facefont" size="18" weight="BOLD" color="#FFD8D8D8"><Template>%s<Parameter expression="[DAY_OF_WEEK_S]" /></Template></Font></Text></PartText>'
             '<PartText x="133" y="210" width="162" height="30"><Variant mode="AMBIENT" target="alpha" value="200" /><Text align="CENTER"><Font family="facefont" size="18" weight="BOLD" color="#FFD8D8D8">DIGITAL MODE</Font></Text></PartText>'
             '<PartText x="310" y="211" width="80" height="28"><Variant mode="AMBIENT" target="alpha" value="200" /><Text align="CENTER"><Font family="facefont" size="18" weight="BOLD" color="#FFD8D8D8"><Template>%s %s<Parameter expression="[MONTH_S]" /><Parameter expression="[DAY_Z]" /></Template></Font></Text></PartText>')
    _arcs = []
    for aid, (mid, ccw) in enumerate([(315, False), (45, False), (225, True), (135, True)]):
        a0, a1 = (mid + 28, mid - 28) if ccw else (mid - 28, mid + 28)
        direction = "COUNTER_CLOCKWISE" if ccw else "CLOCKWISE"
        circ = (f'<PartText x="0" y="0" width="450" height="450"><TextCircular centerX="225" centerY="225" width="366" height="366" '
                f'startAngle="{a0}" endAngle="{a1}" direction="{direction}" align="CENTER">'
                f'<Font family="facefont" size="19" weight="BOLD" color="[CONFIGURATION.themeColor.0]">'
                f'<Template><![CDATA[%s]]><Parameter expression="[COMPLICATION.TEXT]"/></Template></Font></TextCircular></PartText>')
        circ_long = circ.replace("[COMPLICATION.TEXT]", "[COMPLICATION.TITLE]")
        _atrack = f'<PartDraw x="0" y="0" width="450" height="450"><Arc centerX="225" centerY="225" width="380" height="380" startAngle="{mid - 28}" endAngle="{mid + 28}"><Stroke color="#33FFFFFF" thickness="5" cap="ROUND"/></Arc></PartDraw>'
        circ = _atrack + circ; circ_long = _atrack + circ_long
        _aprog = (f'<PartDraw x="0" y="0" width="450" height="450"><Arc centerX="225" centerY="225" width="380" height="380" startAngle="{mid - 28}" endAngle="{mid + 28}"><Stroke color="#33FFFFFF" thickness="5" cap="ROUND"/></Arc>'
                  f'<Arc centerX="225" centerY="225" width="380" height="380" startAngle="{mid - 28}" endAngle="{mid + 28}"><Transform target="endAngle" value="{mid - 28} + ([COMPLICATION.RANGED_VALUE_VALUE] - [COMPLICATION.RANGED_VALUE_MIN]) * 56 / clamp([COMPLICATION.RANGED_VALUE_MAX] - [COMPLICATION.RANGED_VALUE_MIN], 1, 1000000)"/><Stroke color="[CONFIGURATION.themeColor.0]" thickness="5" cap="ROUND"/></Arc></PartDraw>')
        _arcs.append(f'<ComplicationSlot slotId="arc{aid}" x="0" y="0" width="450" height="450" supportedTypes="SHORT_TEXT LONG_TEXT RANGED_VALUE GOAL_PROGRESS">'
                     f'<DefaultProviderPolicy defaultSystemProvider="EMPTY" defaultSystemProviderType="SHORT_TEXT"/>'
                     f'<BoundingArc centerX="225" centerY="225" width="380" height="380" thickness="36" startAngle="{mid - 28}" endAngle="{mid + 28}"/>'
                     f'<Complication type="SHORT_TEXT">{circ}</Complication><Complication type="LONG_TEXT">{circ_long}</Complication><Complication type="RANGED_VALUE">{_aprog}{circ}</Complication><Complication type="GOAL_PROGRESS">{_aprog}{circ}</Complication></ComplicationSlot>')
    _slots_et = _et_norm(slot_elements(spec, "adventure") + "".join(_arcs))
    _opts = "\n".join(f'      <ColorOption id="{oid}" displayName="{name}" colors="{col}" />' for oid, name, col in [
        ("radar", "Radar", "#FFEDFFAA"), ("submarine", "Submarine", "#FFE4E4E4"), ("cyborg", "Cyborg", "#FFD593FE"),
        ("sealab", "Sealab", "#FFAEDFFF"), ("thermal", "Thermal", "#FFFF7B78"), ("voltage", "Voltage", "#FF73E1A5"), ("ocean", "Ocean Research", "#FFB0F1D9")])
    return (f'<?xml version="1.0"?>\n<!-- Original WFF redraw mirroring stock Adventure WCF element structure; own fonts/artwork. -->\n'
            f'<WatchFace width="450" height="450">\n  <Metadata key="CLOCK_TYPE" value="DIGITAL" />\n  <Metadata key="PREVIEW_TIME" value="10:09:36" />\n'
            f'  <UserConfigurations>\n    <ColorConfiguration id="themeColor" displayName="Color" defaultValue="thermal">\n{_opts}\n    </ColorConfiguration>\n  </UserConfigurations>\n'
            f'  <Scene backgroundColor="#FF000000">\n'
            f'    <PartImage x="0" y="0" width="450" height="450"><Image resource="bg" /></PartImage>\n'
            f'    <PartDraw x="0" y="0" width="450" height="450">{"".join(_ticks)}</PartDraw>\n'
            f'    {_frame}\n'
            f'    <PartImage x="216" y="27" width="18" height="14"><Variant mode="AMBIENT" target="alpha" value="180" /><Image resource="triangle" /></PartImage>\n'
            f'    {_pills}\n'
            f'    {_txts}\n'
            f'    {_slots_et}\n  \n  \n  </Scene>\n</WatchFace>\n')

def _wf_chronograph():
    _bezel = [(500,43),(400,54),(300,72),(240,90),(200,108),(180,120),(160,135),(150,144),(140,156),(130,166),(120,180),(110,196),(100,216),(90,240),(85,255),(80,270),(75,288),(70,309),(65,332),(60,0)]
    _dots = ['<Variant mode="AMBIENT" target="alpha" value="150" />']
    for _, _deg in _bezel:
        _a = math.radians(_deg - 90); _c, _s = math.cos(_a), math.sin(_a)
        _dots.append(f'<Ellipse x="{225 + 196.9 * _c - 3.75:.1f}" y="{225 + 196.9 * _s - 3.75:.1f}" width="7.5" height="7.5"><Fill color="#FFD4FF13" /></Ellipse>')
    _tachy = ['<PartText x="0" y="0" width="450" height="450"><Variant mode="AMBIENT" target="alpha" value="150" /><TextCircular centerX="225" centerY="225" width="424" height="424" startAngle="4" endAngle="41" direction="CLOCKWISE" align="CENTER"><Font family="facefont" size="17" weight="BOLD" color="#FF343B2D">TACHYMETER</Font></TextCircular></PartText>']
    for _val, _deg in _bezel:
        _ccw = 90 < _deg < 270
        _a0, _a1 = ((_deg + 12) % 360, (_deg - 12) % 360) if _ccw else ((_deg - 12) % 360, (_deg + 12) % 360)
        _dir = "COUNTER_CLOCKWISE" if _ccw else "CLOCKWISE"
        _tachy.append(f'<PartText x="0" y="0" width="450" height="450"><Variant mode="AMBIENT" target="alpha" value="150" /><TextCircular centerX="225" centerY="225" width="426" height="426" startAngle="{_a0:.1f}" endAngle="{_a1:.1f}" direction="{_dir}" align="CENTER"><Font family="facefont" size="18" weight="BOLD" color="#FF343B2D">{_val}</Font></TextCircular></PartText>')
    _ticks = ['<Variant mode="AMBIENT" target="alpha" value="150" />']
    for _i in range(120):
        _a = math.radians(_i * 3 - 90); _c, _s = math.cos(_a), math.sin(_a)
        _r0, _r1, _col, _th = (169.0, 187.5, "#FF343B2D", "3.5") if _i % 5 == 0 else (176.5, 187.5, "#80343B2D", "2.2")
        _ticks.append(f'<Line startX="{225 + _r0 * _c:.1f}" startY="{225 + _r0 * _s:.1f}" endX="{225 + _r1 * _c:.1f}" endY="{225 + _r1 * _s:.1f}"><Stroke color="{_col}" thickness="{_th}" cap="ROUND" /></Line>')
    _hrs = []
    for _h, _deg in [("12",0),("1",30),("2",60),("4",120),("5",150),("7",210),("8",240),("10",300),("11",330)]:
        _ccw = 90 < _deg < 270
        _a0, _a1 = ((_deg + 12) % 360, (_deg - 12) % 360) if _ccw else ((_deg - 12) % 360, (_deg + 12) % 360)
        _dir = "COUNTER_CLOCKWISE" if _ccw else "CLOCKWISE"
        _hrs.append(f'<PartText x="0" y="0" width="450" height="450"><Variant mode="AMBIENT" target="alpha" value="180" /><TextCircular centerX="225" centerY="225" width="302" height="302" startAngle="{_a0:.1f}" endAngle="{_a1:.1f}" direction="{_dir}" align="CENTER"><Font family="facefont" size="25" weight="BOLD" color="#FF343B2D">{_h}</Font></TextCircular></PartText>')
    _subs = ['<Variant mode="AMBIENT" target="alpha" value="150" />']
    for _cx, _cy in [(123.75, 225.0), (326.25, 225.0), (225.0, 326.25)]:
        _subs.append(f'<Ellipse x="{_cx - 56.25:.2f}" y="{_cy - 56.25:.2f}" width="112.50" height="112.50"><Fill color="#FF2B342C" /></Ellipse>')
        for _i in range(36):
            _a = math.radians(_i * 10 - 90); _c, _s = math.cos(_a), math.sin(_a)
            _r0, _r1, _col, _th = (45.0, 53.5, "#FF9BA79B", "2.2") if _i % 3 == 0 else (48.5, 53.5, "#999BA79B", "1.5")
            _subs.append(f'<Line startX="{_cx + _r0 * _c:.1f}" startY="{_cy + _r0 * _s:.1f}" endX="{_cx + _r1 * _c:.1f}" endY="{_cy + _r1 * _s:.1f}"><Stroke color="{_col}" thickness="{_th}" cap="ROUND" /></Line>')
    _sub_txt = "".join(f'<PartText x="{_x}" y="{_y}" width="30" height="22"><Variant mode="AMBIENT" target="alpha" value="160" /><Text align="CENTER"><Font family="facefont" size="21" weight="BOLD" color="#FF9BA79B">{_lab}</Font></Text></PartText>'
                       for _x, _y, _lab in [(109,186,"12"),(137,214,"3"),(109,242,"6"),(80,214,"9"),(311,186,"30"),(336,228,"10"),(287,228,"20"),(210,287,"60"),(238,315,"15"),(210,344,"30"),(182,315,"45")])
    _wx = _et_norm(box_slot("wx", 170, 160, 111, 19, "EMPTY", color="#FF202124"))
    return ('<?xml version="1.0"?>\n<!-- Original WFF redraw mirroring stock chronograph WCF element structure; own fonts/artwork. -->\n'
            '<WatchFace width="450" height="450">\n  <Metadata key="CLOCK_TYPE" value="ANALOG" />\n  <Metadata key="PREVIEW_TIME" value="10:09:36" />\n'
            '  <Scene backgroundColor="#FF000000">\n'
            '    <PartImage x="0" y="0" width="450" height="450"><Image resource="bg" /></PartImage>\n'
            '    <PartDraw x="0" y="0" width="450" height="450"><Variant mode="AMBIENT" target="alpha" value="120" /><Ellipse x="0" y="0" width="450" height="450"><Fill color="#FFA4B4AE" /></Ellipse><Ellipse x="37.5" y="37.5" width="375" height="375"><Fill color="#FFD9E4D8" /></Ellipse></PartDraw>\n'
            f'    <PartDraw x="0" y="0" width="450" height="450">{"".join(_dots)}</PartDraw>\n'
            f'    {"".join(_tachy)}\n'
            f'    <PartDraw x="0" y="0" width="450" height="450">{"".join(_ticks)}</PartDraw>\n'
            f'    {"".join(_hrs)}\n'
            f'    <PartDraw x="0" y="0" width="450" height="450">{"".join(_subs)}</PartDraw>\n'
            f'    {_sub_txt}\n'
            '    <PartText x="140" y="96" width="170" height="25"><Variant mode="AMBIENT" target="alpha" value="190" /><Text align="CENTER"><Font family="facefont" size="23" weight="BOLD" color="#CC343B2D"><Template>%s %s<Parameter expression="[MONTH_S]" /><Parameter expression="[DAY]" /></Template></Font></Text></PartText>\n'
            '    <Condition><Expressions><Expression name="c12">[IS_24_HOUR_MODE] == 0</Expression><Expression name="c24">[IS_24_HOUR_MODE] == 1</Expression></Expressions><Compare expression="c12"><PartText x="125" y="122" width="200" height="26"><Variant mode="AMBIENT" target="alpha" value="190" /><Text align="CENTER"><Font family="facefont" size="24" weight="BOLD" color="#CC343B2D"><Template>%d:%s %s<Parameter expression="[HOUR_1_12]" /><Parameter expression="[MINUTE_Z]" /><Parameter expression="[AMPM_STRING_SHORT]" /></Template></Font></Text></PartText></Compare><Compare expression="c24"><PartText x="125" y="122" width="200" height="26"><Variant mode="AMBIENT" target="alpha" value="190" /><Text align="CENTER"><Font family="facefont" size="24" weight="BOLD" color="#CC343B2D"><Template>%d:%s<Parameter expression="[HOUR_0_23]" /><Parameter expression="[MINUTE_Z]" /></Template></Font></Text></PartText></Compare></Condition>\n'
            f'    {_wx}\n    \n'
            '    <PartImage x="118" y="169" width="11" height="62" pivotX="0.5" pivotY="0.90323"><Variant mode="AMBIENT" target="alpha" value="0" /><Image resource="subdial_hand" /></PartImage><PartImage x="321" y="169" width="11" height="62" pivotX="0.5" pivotY="0.90323"><Variant mode="AMBIENT" target="alpha" value="0" /><Image resource="subdial_hand" /></PartImage><PartImage x="220" y="270" width="11" height="62" pivotX="0.5" pivotY="0.90323"><Variant mode="AMBIENT" target="alpha" value="0" /><Transform target="angle" value="[SECOND] * 6" /><Image resource="subdial_hand" /></PartImage>\n'
            '    <AnalogClock x="0" y="0" width="450" height="450"><HourHand resource="hour_hand" x="212" y="99" width="27" height="139" pivotX="0.5" pivotY="0.90360"><Variant mode="AMBIENT" target="alpha" value="160" /></HourHand><MinuteHand resource="minute_hand" x="214" y="60" width="23" height="177" pivotX="0.5" pivotY="0.93503"><Variant mode="AMBIENT" target="alpha" value="160" /></MinuteHand></AnalogClock><PartDraw x="221" y="221" width="8" height="8"><Ellipse x="0" y="0" width="8" height="8"><Fill color="#FFD9E4D8" /></Ellipse></PartDraw>\n'
            '  </Scene>\n</WatchFace>\n')

def _wf_corsa():
    spec = SPEC["corsa"]
    _c8 = ['<Variant mode="AMBIENT" target="alpha" value="150" />']
    for _m in range(60):
        if _m % 5 == 0 or _m in (14, 16): continue
        _a = math.radians(_m * 6); _s, _c = math.sin(_a), -math.cos(_a)
        _c8.append(f'<Line startX="{225 + 186.0 * _s:.1f}" startY="{225 + 186.0 * _c:.1f}" endX="{225 + 196.5 * _s:.1f}" endY="{225 + 196.5 * _c:.1f}"><Stroke color="#FF5C6280" thickness="2.4" cap="ROUND" /></Line>')
    _c9 = []
    for _m, _lab in [(5,"05"),(10,"10"),(20,"20"),(25,"25"),(30,"30"),(35,"35"),(40,"40"),(45,"45"),(50,"50"),(55,"55")]:
        _deg = _m * 6; _ccw = 90 < _deg < 270
        _a0, _a1 = ((_deg + 12) % 360, (_deg - 12) % 360) if _ccw else ((_deg - 12) % 360, (_deg + 12) % 360)
        _dir = "COUNTER_CLOCKWISE" if _ccw else "CLOCKWISE"
        _c9.append(f'<PartText x="0" y="0" width="450" height="450"><Variant mode="AMBIENT" target="alpha" value="180" /><TextCircular centerX="225" centerY="225" width="380" height="380" startAngle="{_a0:.1f}" endAngle="{_a1:.1f}" direction="{_dir}" align="CENTER"><Font family="facefont" size="26" weight="BOLD" color="#FFD9DFF7">{_lab}</Font></TextCircular></PartText>')
    _dots11, _pts11 = [], []
    for _k in range(30):
        _ad = math.radians(-(_k * 12 + 6))
        _dots11.append(f'<Ellipse x="{225 + 213.75 * math.cos(_ad) - 2.5:.1f}" y="{225 + 213.75 * math.sin(_ad) - 2.5:.1f}" width="5.0" height="5.0"><Fill color="#FF474160" /></Ellipse>')
        _at = math.radians(-(_k * 12))
        _tx = int(round(225 + 213.75 * math.cos(_at) - 15)); _ty = int(round(225 + 213.75 * math.sin(_at) - 12))
        _pts11.append(f'<PartText x="{_tx}" y="{_ty}" width="30" height="24" pivotX="0.5" pivotY="0.5"><Transform target="angle" value="0 - [SECOND] * 6" /><Text align="CENTER"><Font family="facefont" size="18" weight="BOLD" color="#FF6D707C">{_k * 2:02d}</Font></Text></PartText>')
    _c16 = ['<Variant mode="AMBIENT" target="alpha" value="160" />']
    for _h in range(12):
        _a = math.radians(_h * 30); _s, _c = math.sin(_a), -math.cos(_a)
        _c16.append(f'<Line startX="{145 + 49 * _s:.1f}" startY="{290 + 49 * _c:.1f}" endX="{145 + 61 * _s:.1f}" endY="{290 + 61 * _c:.1f}"><Stroke color="#FFB8C4FF" thickness="5.5" cap="ROUND" /></Line>')
        _a2 = math.radians(_h * 30 + 15); _s2, _c2 = math.sin(_a2), -math.cos(_a2)
        _c16.append(f'<Ellipse x="{145 + 55 * _s2 - 2.6:.1f}" y="{290 + 55 * _c2 - 2.6:.1f}" width="5.2" height="5.2"><Fill color="#FF373B4D" /></Ellipse>')
    _c16.append('<Ellipse x="139.5" y="284.5" width="11.0" height="11.0"><Fill color="#FF5C6280" /></Ellipse>')
    _slots_et = _et_norm(slot_elements(spec, "corsa"))
    return ('<?xml version="1.0"?>\n<!-- Original WFF redraw mirroring stock rushhour (Corsa) WCF element structure; own fonts/artwork. -->\n'
            '<WatchFace width="450" height="450">\n  <Metadata key="CLOCK_TYPE" value="ANALOG" />\n  <Metadata key="PREVIEW_TIME" value="10:09:36" />\n'
            '  <Scene backgroundColor="#FF000000">\n'
            '    <PartImage x="0" y="0" width="450" height="450"><Image resource="bg" /></PartImage>\n'
            f'    <PartDraw x="0" y="0" width="450" height="450">{"".join(_c8)}</PartDraw>\n'
            f'    {"".join(_c9)}\n'
            '    <PartImage x="205" y="19" width="40" height="28"><Variant mode="AMBIENT" target="alpha" value="180" /><Image resource="triangle" /></PartImage>\n'
            f'    <Group x="0" y="0" width="450" height="450" pivotX="0.5" pivotY="0.5" name="corsaGrp1"><Variant mode="AMBIENT" target="alpha" value="0" /><Transform target="angle" value="[SECOND] * 6" /><PartDraw x="0" y="0" width="450" height="450">{"".join(_dots11)}</PartDraw>{"".join(_pts11)}</Group>\n'
            '    <Group x="0" y="0" width="450" height="450" name="corsaGrp2"><Variant mode="AMBIENT" target="alpha" value="0" /><PartDraw x="392" y="204" width="56" height="42"><RoundRectangle x="0" y="0" width="56" height="42" cornerRadiusX="21" cornerRadiusY="21"><Fill color="#FF000000" /></RoundRectangle><RoundRectangle x="0" y="0" width="56" height="42" cornerRadiusX="21" cornerRadiusY="21"><Fill color="#FF5C6280" /></RoundRectangle><RoundRectangle x="4" y="4" width="48" height="34" cornerRadiusX="17" cornerRadiusY="17"><Fill color="#FF000000" /></RoundRectangle></PartDraw><PartText x="392" y="204" width="56" height="42"><Text align="CENTER"><Font family="facefont" size="25" weight="BOLD" color="#FFB8C4FF"><Template>%s<Parameter expression="[SECOND_Z]" /></Template></Font></Text></PartText></Group>\n'
            f'    {_slots_et}\n    \n'
            '    <PartDraw x="72" y="151" width="124" height="64"><Variant mode="AMBIENT" target="alpha" value="160" /><RoundRectangle x="0" y="0" width="124" height="64" cornerRadiusX="32" cornerRadiusY="32"><Fill color="#FF212226" /></RoundRectangle><RoundRectangle x="5" y="5" width="114" height="54" cornerRadiusX="27" cornerRadiusY="27"><Fill color="#FF000000" /></RoundRectangle><RoundRectangle x="9" y="9" width="106" height="46" cornerRadiusX="23" cornerRadiusY="23"><Fill color="#FF36383E" /></RoundRectangle></PartDraw><DigitalClock x="0" y="0" width="450" height="450"><TimeText format="hh:mm" hourFormat="SYNC_TO_DEVICE" align="CENTER" x="72" y="151" width="124" height="64"><Font family="facefont" size="37" weight="BOLD" color="#FFD9DFF7" /></TimeText></DigitalClock>\n'
            f'    <PartDraw x="0" y="0" width="450" height="450">{"".join(_c16)}</PartDraw><Group x="83" y="228" width="124" height="124" pivotX="0.5" pivotY="0.5" name="corsaGrp3"><Variant mode="AMBIENT" target="alpha" value="180" /><Transform target="angle" value="[HOUR_ANGLE]" /><PartDraw x="0" y="0" width="124" height="124"><Rectangle x="44" y="0" width="36" height="20"><Fill color="#FF000000" /></Rectangle><RoundRectangle x="54.5" y="1" width="15" height="38" cornerRadiusX="7.5" cornerRadiusY="7.5"><Fill color="#FFB1A3EF" /></RoundRectangle><RoundRectangle x="58.2" y="4.7" width="7.6" height="30.6" cornerRadiusX="3.8" cornerRadiusY="3.8"><Fill color="#FF000000" /></RoundRectangle></PartDraw></Group><PartText x="147" y="290" width="48" height="40"><Variant mode="AMBIENT" target="alpha" value="220" /><Text align="CENTER"><Font family="facefont" size="31" weight="BOLD" color="#FFB8C4FF"><Template>%d<Parameter expression="[HOUR_1_12]" /></Template></Font></Text></PartText>\n'
            '    <PartText x="214" y="282" width="72" height="28"><Variant mode="AMBIENT" target="alpha" value="220" /><Text align="CENTER"><Font family="facefont" size="25" weight="BOLD" color="#FFB8C4FF"><Template>%s<Parameter expression="[DAY_OF_WEEK_S]" /></Template></Font></Text></PartText><PartDraw x="214" y="317" width="72" height="56"><Variant mode="AMBIENT" target="alpha" value="160" /><RoundRectangle x="0" y="0" width="72" height="56" cornerRadiusX="28" cornerRadiusY="28"><Fill color="#FF181622" /></RoundRectangle><RoundRectangle x="5" y="5" width="62" height="46" cornerRadiusX="23" cornerRadiusY="23"><Fill color="#FF000000" /></RoundRectangle><RoundRectangle x="9" y="9" width="54" height="38" cornerRadiusX="19" cornerRadiusY="19"><Fill color="#FF353148" /></RoundRectangle></PartDraw><PartText x="214" y="317" width="72" height="56"><Variant mode="AMBIENT" target="alpha" value="220" /><Text align="CENTER"><Font family="facefont" size="33" weight="BOLD" color="#FFB1A3EF"><Template>%s<Parameter expression="[DAY_Z]" /></Template></Font></Text></PartText>\n'
            '    <AnalogClock x="0" y="0" width="450" height="450"><MinuteHand resource="minute_hand" x="213" y="63" width="24" height="164" pivotX="0.5" pivotY="0.98780" /></AnalogClock><PartDraw x="213" y="213" width="24" height="24"><Ellipse x="0.7" y="0.7" width="22.6" height="22.6"><Fill color="#FF5C6280" /></Ellipse><Ellipse x="5.9" y="5.9" width="12.2" height="12.2"><Fill color="#FF000000" /></Ellipse></PartDraw>\n'
            '  </Scene>\n</WatchFace>\n')

def _wf_create():
    _bfonts = "<BitmapFonts>" + "".join(
        f'<BitmapFont name="fur{_p}">' + "".join(f'<Character name="{_d}" resource="cd_{_p}_{_d}" width="149" height="188" />' for _d in range(10)) + '</BitmapFont>'
        for _p in range(4)
    ) + '<BitmapFont name="furcolon"><Character name=":" resource="bf_colon" width="60" height="192" /></BitmapFont></BitmapFonts>'
    _arcs_et = _et_norm(quad_arc_slots("createArc", "#FFFCEC96"))
    def _fd(x, y, w, h, fam, sz, expr):
        return f'<PartText x="{x}" y="{y}" width="{w}" height="{h}"><Text align="CENTER"><BitmapFont family="{fam}" size="{sz}" color="#FFFFFFFF"><Template>%d<Parameter expression="{expr}" /></Template></BitmapFont></Text></PartText>'
    def _aod(gname):
        return (f'<Group x="0" y="0" width="450" height="450" alpha="0" name="{gname}"><Variant mode="AMBIENT" target="alpha" value="190" />'
                '<Condition><Expressions><Expression name="a12">[IS_24_HOUR_MODE] == 0</Expression><Expression name="a24">[IS_24_HOUR_MODE] == 1</Expression></Expressions>'
                '<Compare expression="a12"><PartText x="100" y="55" width="250" height="175"><Text align="CENTER"><Font family="facefont" size="160" weight="BOLD" color="#FFFFFFFF"><Template>%d%d<Parameter expression="floor([HOUR_1_12]/10)" /><Parameter expression="[HOUR_1_12]%10" /></Template></Font></Text></PartText></Compare>'
                '<Compare expression="a24"><PartText x="100" y="55" width="250" height="175"><Text align="CENTER"><Font family="facefont" size="160" weight="BOLD" color="#FFFFFFFF"><Template>%d%d<Parameter expression="floor([HOUR_0_23]/10)" /><Parameter expression="[HOUR_0_23]%10" /></Template></Font></Text></PartText></Compare></Condition>'
                '<PartText x="100" y="220" width="250" height="175"><Text align="CENTER"><Font family="facefont" size="160" weight="BOLD" color="#FFFFFFFF"><Template>%s<Parameter expression="[MINUTE_Z]" /></Template></Font></Text></PartText></Group>')
    _s12 = _fd(76,48,149,188,"fur0",188,"floor([HOUR_1_12]/10)") + _fd(225,48,149,188,"fur1",188,"[HOUR_1_12]%10") + _fd(76,236,149,188,"fur2",188,"floor([MINUTE]/10)") + _fd(225,236,149,188,"fur3",188,"[MINUTE]%10")
    _s24 = _fd(76,48,149,188,"fur0",188,"floor([HOUR_0_23]/10)") + _fd(225,48,149,188,"fur1",188,"[HOUR_0_23]%10") + _fd(76,236,149,188,"fur2",188,"floor([MINUTE]/10)") + _fd(225,236,149,188,"fur3",188,"[MINUTE]%10")
    _stacked = (f'<Group x="0" y="0" width="450" height="450" name="createGrp1"><Variant mode="AMBIENT" target="alpha" value="0" /><Condition><Expressions><Expression name="q12">[IS_24_HOUR_MODE] == 0</Expression><Expression name="q24">[IS_24_HOUR_MODE] == 1</Expression></Expressions><Compare expression="q12">{_s12}</Compare><Compare expression="q24">{_s24}</Compare></Condition></Group>'
                + _aod("createGrp2")
                + '<PartText x="22" y="198" width="76" height="26"><Variant mode="AMBIENT" target="alpha" value="180" /><Text align="END"><Font family="facefont" size="22" weight="BOLD" color="#FFFFFFFF"><Template>%s<Parameter expression="[MONTH_S]" /></Template></Font></Text></PartText>'
                '<PartText x="22" y="224" width="76" height="26"><Variant mode="AMBIENT" target="alpha" value="180" /><Text align="END"><Font family="facefont" size="22" weight="BOLD" color="#FFFFFFFF"><Template>%s<Parameter expression="[DAY_Z]" /></Template></Font></Text></PartText>'
                '<PartText x="352" y="211" width="76" height="26"><Variant mode="AMBIENT" target="alpha" value="180" /><Text align="START"><Font family="facefont" size="22" weight="BOLD" color="#FFFFFFFF"><Template>%s<Parameter expression="[DAY_OF_WEEK_S]" /></Template></Font></Text></PartText>')
    _fc = '<PartText x="207" y="168" width="36" height="112"><Text align="CENTER"><BitmapFont family="furcolon" size="112" color="#FFFFFFFF">:</BitmapFont></Text></PartText>'
    _h12 = _fd(20,140,94,169,"fur0",118,"floor([HOUR_1_12]/10)") + _fd(114,140,94,169,"fur1",118,"[HOUR_1_12]%10") + _fc + _fd(242,140,94,169,"fur2",118,"floor([MINUTE]/10)") + _fd(336,140,94,169,"fur3",118,"[MINUTE]%10")
    _h24 = _fd(20,140,94,169,"fur0",118,"floor([HOUR_0_23]/10)") + _fd(114,140,94,169,"fur1",118,"[HOUR_0_23]%10") + _fc + _fd(242,140,94,169,"fur2",118,"floor([MINUTE]/10)") + _fd(336,140,94,169,"fur3",118,"[MINUTE]%10")
    _haod = ('<Group x="0" y="0" width="450" height="450" alpha="0" name="createGrp4"><Variant mode="AMBIENT" target="alpha" value="190" />'
             '<DigitalClock x="0" y="0" width="450" height="450"><TimeText format="hh:mm" hourFormat="SYNC_TO_DEVICE" align="CENTER" x="20" y="140" width="410" height="169">'
             '<Font family="facefont" size="118" weight="BOLD" color="#FFFFFFFF" /></TimeText></DigitalClock></Group>')
    _horiz = ('<PartText x="125" y="75" width="200" height="30"><Variant mode="AMBIENT" target="alpha" value="180" /><Text align="CENTER"><Font family="facefont" size="24" weight="BOLD" color="#FFFFFFFF"><Template>%s %s<Parameter expression="[MONTH_S]" /><Parameter expression="[DAY_Z]" /></Template></Font></Text></PartText>'
              f'<Group x="0" y="0" width="450" height="450" name="createGrp3"><Variant mode="AMBIENT" target="alpha" value="0" /><Condition><Expressions><Expression name="hq12">[IS_24_HOUR_MODE] == 0</Expression><Expression name="hq24">[IS_24_HOUR_MODE] == 1</Expression></Expressions><Compare expression="hq12">{_h12}</Compare><Compare expression="hq24">{_h24}</Compare></Condition></Group>'
              + _haod)
    return (f'<?xml version="1.0"?>\n<!-- Original WFF redraw mirroring stock bananafonts (Create) WCF element structure; own fonts/artwork. -->\n'
            f'<WatchFace width="450" height="450">\n  <Metadata key="CLOCK_TYPE" value="DIGITAL" />\n  <Metadata key="PREVIEW_TIME" value="10:09:36" />\n'
            f'  <UserConfigurations>\n    <ListConfiguration id="layout" displayName="Layout" defaultValue="stacked">\n'
            f'      <ListOption id="stacked" displayName="Stacked" />\n      <ListOption id="horizontal" displayName="Horizontal" />\n'
            f'    </ListConfiguration>\n  </UserConfigurations>\n  {_bfonts}\n'
            f'  <Scene backgroundColor="#FF000000">\n'
            f'    <PartImage x="0" y="0" width="450" height="450"><Image resource="bg" /></PartImage>\n'
            f'    {_arcs_et}\n'
            f'    <ListConfiguration id="layout">\n'
            f'      <ListOption id="stacked"><Group name="createStacked" x="0" y="0" width="450" height="450">{_stacked}</Group></ListOption>\n'
            f'      <ListOption id="horizontal"><Group name="createHorizontal" x="0" y="0" width="450" height="450">{_horiz}</Group></ListOption>\n'
            f'    </ListConfiguration>\n  </Scene>\n</WatchFace>\n')

def _wf_curry():
    _y8 = ['<Variant mode="AMBIENT" target="alpha" value="180" />']
    for _m in range(60):
        _a = math.radians(_m * 6); _s, _c = math.sin(_a), -math.cos(_a)
        _r0, _r1, _th = (173.4, 195.0, "3.8") if _m % 5 == 0 else (188.4, 195.0, "3.0")
        _y8.append(f'<Line startX="{225 + _r0 * _s:.1f}" startY="{225 + _r0 * _c:.1f}" endX="{225 + _r1 * _s:.1f}" endY="{225 + _r1 * _c:.1f}"><Stroke color="#FFE7E0D3" thickness="{_th}" cap="ROUND" /></Line>')
    _y9 = ['<Variant mode="AMBIENT" target="alpha" value="150" />']
    for _m in range(10, 51):
        _a = math.radians(_m * 6 - 90); _c, _s = math.cos(_a), math.sin(_a)
        _r0, _th = (105.5, "3.5") if _m % 5 == 0 else (113.0, "2.8")
        _y9.append(f'<Line startX="{225 + _r0 * _c:.1f}" startY="{225 + _r0 * _s:.1f}" endX="{225 + 119.1 * _c:.1f}" endY="{225 + 119.1 * _s:.1f}"><Stroke color="#80A79B93" thickness="{_th}" cap="ROUND" /></Line>')
    _onums = "".join(f'<PartText x="{_x}" y="{_y}" width="44" height="32"><Variant mode="AMBIENT" target="alpha" value="180" /><Text align="CENTER"><Font family="facefont" size="26" weight="BOLD" color="#FFE7E0D3">{_lab}</Font></Text></PartText>'
                     for _x, _y, _lab in [(282,73,"1"),(339,130,"2"),(360,209,"3"),(339,288,"4"),(282,345,"5"),(203,366,"6"),(124,345,"7"),(67,288,"8"),(46,209,"9"),(67,130,"10"),(124,73,"11"),(203,52,"12")])
    _inums = "".join(f'<PartText x="{_x}" y="{_y}" width="34" height="22"><Variant mode="AMBIENT" target="alpha" value="150" /><Text align="CENTER"><Font family="facefont" size="18" weight="BOLD" color="#FFA79B93">{_lab}</Font></Text></PartText>'
                     for _x, _y, _lab in [(284,170,"10"),(296,214,"15"),(284,258,"20"),(252,290,"25"),(208,302,"30"),(164,290,"35"),(132,258,"40"),(120,214,"45"),(132,170,"50")])
    _rims = [box_slot("wx", 170, 156, 111, 26, "EMPTY", color="#FFF0795A", bulb="#FF3A241C")]
    for _aid, (_mid, _prov) in enumerate([(315, "EMPTY"), (45, "EMPTY"), (135, "EMPTY"), (225, "EMPTY")]):
        _flip = 90 < _mid < 270
        _a0, _a1 = (_mid + 30, _mid - 30) if _flip else (_mid - 30, _mid + 30)
        _dir = "COUNTER_CLOCKWISE" if _flip else "CLOCKWISE"
        _circ = (f'<PartText x="0" y="0" width="436" height="436"><TextCircular centerX="218" centerY="218" width="422" height="422" startAngle="{_a0}" endAngle="{_a1}" direction="{_dir}" align="CENTER">'
                 f'<Font family="facefont" size="24" weight="BOLD" color="#FFF0795A"><Template><![CDATA[%s]]><Parameter expression="[COMPLICATION.TEXT]"/></Template></Font></TextCircular></PartText>')
        _s0, _s1 = min(_a0, _a1), max(_a0, _a1)
        _track = (f'<PartDraw x="0" y="0" width="436" height="436"><Arc centerX="218" centerY="218" width="422" height="422" startAngle="{_s0}" endAngle="{_s1}"><Stroke color="#FF4A251B" thickness="15" cap="ROUND"/></Arc>'
                  f'<Arc centerX="218" centerY="218" width="422" height="422" startAngle="{_s0}" endAngle="{_s1}"><Transform target="endAngle" value="{_s0} + ([COMPLICATION.RANGED_VALUE_VALUE] - [COMPLICATION.RANGED_VALUE_MIN]) * {_s1 - _s0} / clamp([COMPLICATION.RANGED_VALUE_MAX] - [COMPLICATION.RANGED_VALUE_MIN], 1, 1000000)"/><Stroke color="#FFF0795A" thickness="15" cap="ROUND"/></Arc></PartDraw>')
        _rims.append(f'<ComplicationSlot slotId="rim{_aid}" x="7" y="7" width="436" height="436" supportedTypes="SHORT_TEXT LONG_TEXT RANGED_VALUE GOAL_PROGRESS">'
                     f'<DefaultProviderPolicy defaultSystemProvider="{_prov}" defaultSystemProviderType="SHORT_TEXT"/>'
                     f'<BoundingArc centerX="218" centerY="218" width="422" height="422" thickness="15" startAngle="{_a0}" endAngle="{_a1}"/>'
                     f'<Complication type="SHORT_TEXT">{_track}{_circ}</Complication><Complication type="LONG_TEXT">{_track}{_circ}</Complication>'
                     f'<Complication type="RANGED_VALUE">{_track}{_circ}</Complication><Complication type="GOAL_PROGRESS">{_track}{_circ}</Complication></ComplicationSlot>')
    _slots_et = _et_norm("".join(_rims))
    return ('<?xml version="1.0"?>\n<!-- Original WFF redraw mirroring stock scanalog (Curry) WCF element structure; own fonts/artwork. -->\n'
            '<WatchFace width="450" height="450">\n  <Metadata key="CLOCK_TYPE" value="ANALOG" />\n  <Metadata key="PREVIEW_TIME" value="10:09:36" />\n'
            '  <Scene backgroundColor="#FF000000">\n'
            '    <PartImage x="0" y="0" width="450" height="450"><Image resource="bg" /></PartImage>\n'
            f'    <PartDraw x="0" y="0" width="450" height="450">{"".join(_y8)}</PartDraw>\n'
            f'    <PartDraw x="0" y="0" width="450" height="450">{"".join(_y9)}</PartDraw>\n'
            f'    {_onums}\n    {_inums}\n'
            '    <PartText x="140" y="103" width="170" height="28"><Variant mode="AMBIENT" target="alpha" value="220" /><Text align="CENTER"><Font family="facefont" size="26" weight="BOLD" color="#FFF0795A"><Template>%s-%s<Parameter expression="[MONTH_Z]" /><Parameter expression="[DAY_Z]" /></Template></Font></Text></PartText>\n'
            '    <Condition><Expressions><Expression name="c12">[IS_24_HOUR_MODE] == 0</Expression><Expression name="c24">[IS_24_HOUR_MODE] == 1</Expression></Expressions><Compare expression="c12"><PartText x="95" y="129" width="260" height="28"><Variant mode="AMBIENT" target="alpha" value="0" /><Text align="CENTER"><Font family="facefont" size="26" weight="BOLD" color="#FFF0795A"><Template>%d:%s:%s %s<Parameter expression="[HOUR_1_12]" /><Parameter expression="[MINUTE_Z]" /><Parameter expression="[SECOND_Z]" /><Parameter expression="[AMPM_STRING_SHORT]" /></Template></Font></Text></PartText><Group x="0" y="0" width="450" height="450" alpha="0" name="curryGrp1"><Variant mode="AMBIENT" target="alpha" value="220" /><PartText x="95" y="129" width="260" height="28"><Text align="CENTER"><Font family="facefont" size="26" weight="BOLD" color="#FFF0795A"><Template>%d:%s %s<Parameter expression="[HOUR_1_12]" /><Parameter expression="[MINUTE_Z]" /><Parameter expression="[AMPM_STRING_SHORT]" /></Template></Font></Text></PartText></Group></Compare><Compare expression="c24"><PartText x="95" y="129" width="260" height="28"><Variant mode="AMBIENT" target="alpha" value="0" /><Text align="CENTER"><Font family="facefont" size="26" weight="BOLD" color="#FFF0795A"><Template>%d:%s:%s<Parameter expression="[HOUR_0_23]" /><Parameter expression="[MINUTE_Z]" /><Parameter expression="[SECOND_Z]" /></Template></Font></Text></PartText><Group x="0" y="0" width="450" height="450" alpha="0" name="curryGrp2"><Variant mode="AMBIENT" target="alpha" value="220" /><PartText x="95" y="129" width="260" height="28"><Text align="CENTER"><Font family="facefont" size="26" weight="BOLD" color="#FFF0795A"><Template>%d:%s<Parameter expression="[HOUR_0_23]" /><Parameter expression="[MINUTE_Z]" /></Template></Font></Text></PartText></Group></Compare></Condition>\n'
            f'    {_slots_et}\n  \n'
            '    <AnalogClock x="0" y="0" width="450" height="450"><HourHand resource="hour_hand" x="218" y="99" width="15" height="134" pivotX="0.5" pivotY="0.94030" /><MinuteHand resource="minute_hand" x="221" y="64" width="8" height="170" pivotX="0.5" pivotY="0.94706" /><SecondHand resource="second_hand" x="221" y="64" width="8" height="170" pivotX="0.5" pivotY="0.94706" tintColor="#FFF0795A"><Variant mode="AMBIENT" target="alpha" value="0" /></SecondHand></AnalogClock><PartDraw x="215" y="215" width="20" height="20"><Ellipse x="0" y="0" width="20" height="20"><Fill color="#FFF0795A" /></Ellipse><Ellipse x="5" y="5" width="10" height="10"><Fill color="#FF000000" /></Ellipse></PartDraw>\n'
            '  </Scene>\n</WatchFace>\n')

def _wf_weave():
    spec = SPEC["weave"]
    _tubes = ['<Variant mode="AMBIENT" target="alpha" value="90" />']
    for _x1, _y1, _x2, _y2, _th, _col in _WEAVE_TUBES:
        _c = "#FF" + _col; _h = _th / 2.0
        _tubes.append(f'<Line startX="{_x1:.1f}" startY="{_y1:.1f}" endX="{_x2:.1f}" endY="{_y2:.1f}"><Stroke color="{_c}" thickness="{_th:.1f}" cap="ROUND" /></Line>'
                      f'<Ellipse x="{_x1 - _h:.1f}" y="{_y1 - _h:.1f}" width="{_th:.1f}" height="{_th:.1f}"><Fill color="{_c}" /></Ellipse>'
                      f'<Ellipse x="{_x2 - _h:.1f}" y="{_y2 - _h:.1f}" width="{_th:.1f}" height="{_th:.1f}"><Fill color="{_c}" /></Ellipse>')
    _slots_et = _et_norm(slot_elements(spec, "weave"))
    return ('<?xml version="1.0"?>\n<!-- Original WFF redraw mirroring stock tubes (Weave) WCF element structure; own fonts/artwork. -->\n'
            '<WatchFace width="450" height="450">\n  <Metadata key="CLOCK_TYPE" value="DIGITAL" />\n  <Metadata key="PREVIEW_TIME" value="10:09:36" />\n'
            '  <UserConfigurations>\n    <ListConfiguration id="layout" displayName="Layout" defaultValue="digital">\n'
            '      <ListOption id="digital" displayName="Digital" />\n      <ListOption id="horizontal" displayName="Horizontal" />\n'
            '      <ListOption id="analog" displayName="Analog" />\n    </ListConfiguration>\n  </UserConfigurations>\n'
            '  <Scene backgroundColor="#FF000000">\n'
            '    <PartImage x="0" y="0" width="450" height="450"><Image resource="bg" /></PartImage>\n'
            f'    <PartDraw x="0" y="0" width="450" height="450">{"".join(_tubes)}</PartDraw>\n'
            f'    {_slots_et}\n    \n'
            '    <ListConfiguration id="layout">\n'
            '      <ListOption id="digital"><Group name="weaveDigital" x="0" y="0" width="450" height="450"><PartImage x="82" y="0" width="285" height="450"><Variant mode="AMBIENT" target="alpha" value="0" /><Image resource="clock_scrim_v" /></PartImage><Condition><Expressions><Expression name="w12">[IS_24_HOUR_MODE] == 0</Expression><Expression name="w24">[IS_24_HOUR_MODE] == 1</Expression></Expressions><Compare expression="w12"><PartText x="118" y="48" width="220" height="196"><Variant mode="AMBIENT" target="alpha" value="200" /><Text align="CENTER"><Font family="facefont" size="186" weight="BOLD" color="#FFD2FC00"><Template>%d%d<Parameter expression="floor([HOUR_1_12]/10)" /><Parameter expression="[HOUR_1_12]%10" /></Template></Font></Text></PartText></Compare><Compare expression="w24"><PartText x="118" y="48" width="220" height="196"><Variant mode="AMBIENT" target="alpha" value="200" /><Text align="CENTER"><Font family="facefont" size="186" weight="BOLD" color="#FFD2FC00"><Template>%d%d<Parameter expression="floor([HOUR_0_23]/10)" /><Parameter expression="[HOUR_0_23]%10" /></Template></Font></Text></PartText></Compare></Condition><PartText x="116" y="198" width="220" height="196"><Variant mode="AMBIENT" target="alpha" value="200" /><Text align="CENTER"><Font family="facefont" size="186" weight="BOLD" color="#FFD2FC00"><Template>%s<Parameter expression="[MINUTE_Z]" /></Template></Font></Text></PartText></Group></ListOption>\n'
            '      <ListOption id="horizontal"><Group name="weaveHorizontal" x="0" y="0" width="450" height="450"><PartImage x="0" y="65" width="450" height="290"><Variant mode="AMBIENT" target="alpha" value="0" /><Image resource="clock_scrim_h" /></PartImage><DigitalClock x="0" y="0" width="450" height="450"><TimeText format="hh:mm" hourFormat="SYNC_TO_DEVICE" align="CENTER" x="35" y="125" width="380" height="150"><Font family="facefont" size="165" weight="BOLD" color="#FFD2FC00" /></TimeText></DigitalClock></Group></ListOption>\n'
            '      <ListOption id="analog"><Group name="weaveAnalog" x="0" y="0" width="450" height="450"><AnalogClock x="0" y="0" width="450" height="450"><HourHand resource="hour_hand" x="217" y="96" width="16" height="145" pivotX="0.5" pivotY="0.88966" /><MinuteHand resource="minute_hand" x="217" y="45" width="16" height="196" pivotX="0.5" pivotY="0.91837" /><SecondHand resource="second_hand" x="223" y="19" width="4" height="206" pivotX="0.5" pivotY="1.0" tintColor="#FFD2FC00"><Variant mode="AMBIENT" target="alpha" value="0" /></SecondHand></AnalogClock><PartDraw x="215" y="215" width="20" height="20"><Ellipse x="0" y="0" width="20" height="20"><Fill color="#FFD2FC00" /></Ellipse><Ellipse x="5" y="5" width="10" height="10"><Fill color="#FF000000" /></Ellipse></PartDraw></Group></ListOption>\n'
            '    </ListConfiguration>\n  </Scene>\n</WatchFace>\n')

def watchface(slug, digital_face, accent):
    _CUR_SLUG[0] = slug
    if slug in ("pilot", "pilot_bold"): return _wf_pilot(slug)
    if slug == "bold_utility": return _wf_bold_utility()
    if slug == "expedition": return _wf_expedition()
    if slug == "analog_arcs": return _wf_analog_arcs()
    if slug == "concentric": return _wf_concentric()
    if slug == "modular": return _wf_modular()
    if slug == "reveal": return _wf_reveal()
    if slug == "adventure": return _wf_adventure()
    if slug == "chronograph": return _wf_chronograph()
    if slug == "corsa": return _wf_corsa()
    if slug == "create": return _wf_create()
    if slug == "curry": return _wf_curry()
    if slug == "weave": return _wf_weave()
    spec = SPEC[slug]
    _amb = '<Variant mode="AMBIENT" target="alpha" value="150"/>' if spec.get("ambient_dim") else ""
    if slug == "analog" and spec.get("flavor_opts") and spec.get("dial_accent"):
        scene = (f'<PartImage x="0" y="0" width="450" height="450">{_amb}<Image resource="dial_base"/></PartImage>'
                 f'<PartImage x="0" y="0" width="450" height="450" tintColor="[CONFIGURATION.themeColor.0]">{_amb}<Image resource="dial"/></PartImage>')
    elif slug == "arts_culture":
        scene = '<PartImage x="0" y="0" width="450" height="450"><Variant mode="AMBIENT" target="alpha" value="0"/><Image resource="bg"/></PartImage>'
    else:
        scene = f'<PartImage x="0" y="0" width="450" height="450">{_amb}<Image resource="bg"/></PartImage>'
    if slug == "analog_bold":
        for _lab, _nx, _ny, _nw in [("12", 115, 15, 220), ("9", 21, 128, 140), ("6", 155, 241, 140)]:
            scene += _parttext(_nx, _ny, _nw, 194, 172, "[CONFIGURATION.themeColor.0]", _lab, [], weight="BLACK")
        scene += ('<PartDraw x="328" y="200" width="81" height="53">'
                  '<RoundRectangle x="0" y="0" width="81" height="53" cornerRadiusX="12" cornerRadiusY="12">'
                  '<Stroke color="[CONFIGURATION.themeColor.1]" thickness="4"/></RoundRectangle></PartDraw>')
    if slug == "field":
        _flines = []
        for _m in range(12):
            if _m in (0, 3, 6, 9): continue
            _a = math.radians(_m * 30 - 90)
            _flines.append(f'<Line startX="{225 + 188 * math.cos(_a):.1f}" startY="{225 + 188 * math.sin(_a):.1f}" '
                           f'endX="{225 + 213 * math.cos(_a):.1f}" endY="{225 + 213 * math.sin(_a):.1f}">'
                           f'<Stroke color="#FFD1ABE3" thickness="10"/></Line>')
        scene += f'<PartDraw x="0" y="0" width="450" height="450">{"".join(_flines)}</PartDraw>'
        scene += '<PartImage x="206" y="13" width="38" height="29"><Image resource="triangle"/></PartImage>'
        for _lab, _nx, _ny in [("3", 352, 171), ("6", 155, 359), ("9", -42, 171)]:
            scene += _parttext(_nx, _ny, 140, 108, 78, "#FFD1ABE3", _lab, [])
    if slug == "pacific":
        _plines = []
        for _m in range(60):
            _a = math.radians(_m * 6 - 90); _maj = _m % 5 == 0
            _r0 = 203 if _maj else 213; _r1 = 223
            _col = "[CONFIGURATION.themeColor.0]" if _maj else "#FF52627D"
            _th = 5 if _maj else 3
            _plines.append(f'<Line startX="{225 + _r0 * math.cos(_a):.1f}" startY="{225 + _r0 * math.sin(_a):.1f}" '
                           f'endX="{225 + _r1 * math.cos(_a):.1f}" endY="{225 + _r1 * math.sin(_a):.1f}">'
                           f'<Stroke color="{_col}" thickness="{_th}"/></Line>')
        scene += f'<PartDraw x="0" y="0" width="450" height="450">{"".join(_plines)}</PartDraw>'
        scene += '<PartImage x="196" y="55" width="57" height="44" tintColor="[CONFIGURATION.themeColor.0]"><Image resource="triangle"/></PartImage>'
        for _h in range(1, 12):
            if _h in (3, 9): continue
            if _h == 6:
                scene += '<PartDraw x="210" y="363" width="30" height="44"><RoundRectangle x="0" y="0" width="30" height="44" cornerRadiusX="13" cornerRadiusY="13"><Fill color="[CONFIGURATION.themeColor.0]"/></RoundRectangle></PartDraw>'
            else:
                _a = math.radians(_h * 30 - 90)
                _dx = int(225 + 160 * math.cos(_a) - 16); _dy = int(225 + 160 * math.sin(_a) - 16)
                scene += f'<PartDraw x="{_dx}" y="{_dy}" width="33" height="33"><Ellipse x="0" y="0" width="33" height="33"><Fill color="#FF303A4A"/></Ellipse></PartDraw>'
    if slug == "time_in_time":
        # Main disc sits under the three bubbles (stock bubbles
        # overlap its right edge), so draw it before the slots.
        scene += '<PartDraw x="12" y="90" width="270" height="270"><Ellipse x="0" y="0" width="270" height="270"><Fill color="#FF261E23"/></Ellipse></PartDraw>'
    if slug == "active":
        # Stock element mapping (active20, COMPLICATIONS_LAYOUT_STYLES=Plus):
        # active fill pill (ambient hidden) + AOD outline pill + 5 bulbs + 3 arcs.
        scene += ('<PartDraw x="40" y="181" width="216" height="88"><Variant mode="AMBIENT" target="alpha" value="0"/>'
                  '<RoundRectangle x="0" y="0" width="216" height="88" cornerRadiusX="40" cornerRadiusY="40">'
                  '<Fill color="#FF32191F"/></RoundRectangle></PartDraw>'
                  '<Group name="aodPill" x="0" y="0" width="450" height="450" alpha="0"><Variant mode="AMBIENT" target="alpha" value="255"/>'
                  '<PartDraw x="37" y="178" width="221" height="94">'
                  '<RoundRectangle x="2" y="2" width="217" height="90" cornerRadiusX="44" cornerRadiusY="44">'
                  '<Stroke color="#FFC1A6FF" thickness="4"/></RoundRectangle></PartDraw></Group>')
    _slots_xml = slot_elements(spec, slug)
    scene += _et_norm(_slots_xml) if slug == "active" else _slots_xml
    # arts_culture: ComplicationArcs display:discard in default Standard/Portrait (artsandculture main.css:221); live only in non-default Arcs style, so no arc slots.
    # colorform: ComplicationArcs display:none in default Standard (bananafonts main.css:169); bulb slot in SPEC is the Horizontal-layout bulb (main.css:236).
    if slug == "analog_arcs":
        scene += arcs_outer_slots()
    if spec.get("arc_slot"):
        scene += arcs_arc_slot()
    if slug in ARC_SLOTS:
        _arcs_xml = arc_slots(slug)
        scene += _et_norm(_arcs_xml) if slug == "active" else _arcs_xml
    if slug == "concentric":
        # Rotating minute/second rings: transparent ring PNGs whose
        # angle is driven by time Transform (AbstractPartType allows
        # Transform on PartImage, XSD group/part/abstractPartType.xsd).
        # Numerals rotate with the ring (stock counter-rotates each
        # digit to keep it upright; a bitmap ring cannot), so this is
        # movement-accurate but not orientation-identical.
        scene += ('<PartImage x="0" y="0" width="450" height="450" pivotX="0.5" pivotY="0.5">'
                  '<Variant mode="AMBIENT" target="alpha" value="140"/><Transform target="angle" value="[SECOND] * 6"/><Image resource="ring_sec"/></PartImage>')
        scene += ('<PartImage x="0" y="0" width="450" height="450" pivotX="0.5" pivotY="0.5">'
                  '<Variant mode="AMBIENT" target="alpha" value="140"/><Transform target="angle" value="[MINUTE] * 6 + [SECOND] / 10"/><Image resource="ring_min"/></PartImage>')
        scene += concentric_rings()
        # Mask the minute ring under the minute pill (stock rect-mask).
        scene += ('<PartDraw x="292" y="190" width="158" height="70"><Rectangle x="0" y="0" width="158" height="70">'
                  '<Fill color="#FF000000"/></Rectangle></PartDraw>')
        # Pill outline is live above the masked rings (bg cannot hold
        # it: the mask above would erase the bg outline's interior
        # edges, leaving only its top/bottom strokes).
        scene += ('<PartDraw x="288" y="186" width="182" height="78"><RoundRectangle x="0" y="0" width="182" height="78" cornerRadiusX="39" cornerRadiusY="39">'
                  '<Stroke color="#FF8C8882" thickness="3"/></RoundRectangle></PartDraw>')
    if slug in ("bedtime", "downtime", "school"):
        # Stock previews show only the mode name on the top arc
        # (measured letter centres: radii 149/151/145 at 450, angular
        # steps 8.2/10.3/8.1deg); Koru CSS text is 'Bedtime' /
        # 'Downtime Mode' / 'School Mode' uppercased, but the rendered
        # previews carry BEDTIME / DOWNTIME / SCHOOL alone.
        _mode = {"bedtime": ("BEDTIME", 142, 26, 0.76), "downtime": ("DOWNTIME", 148, 26, 1.05), "school": ("SCHOOL", 145, 26, 0.79)}[slug]
        _txt, _rad, _sz, _fac = _mode
        if slug == "downtime":
            # Stock arc placement is by cumulative glyph advance
            # (letter centres D/O/W/T/I/M/E measured non-uniform on
            # the stock preview), not uniform angular steps.
            _af = _inst_font(*ARC_FONT[slug], _sz)
            _widths = [_af.getlength(_ch) for _ch in _txt]
            _cursor = -(sum(_widths) + 3.0 * (len(_txt) - 1)) / 2
            for _ch, _chw in zip(_txt, _widths):
                _off = _cursor + _chw / 2; _cursor += _chw + 3.0
                _a_deg = math.degrees(_off / _rad)
                _a = math.radians(_a_deg)
                _x = int(225 + _rad * math.sin(_a) - 16); _y = int(225 - _rad * math.cos(_a) - 19)
                scene += _parttext(_x, _y, 36, 40, _sz, "[CONFIGURATION.themeColor.0]", _ch, [], angle=int(round(_a_deg)), weight="BOLD", family="arcfont")
        else:
            _total = len(_txt) * _sz * _fac
            _step = math.degrees(_total / _rad) / max(len(_txt), 1)
            for _i, _ch in enumerate(_txt):
                if _ch == " ": continue
                _a_deg = (_i - (len(_txt) - 1) / 2) * _step
                _a = math.radians(_a_deg)
                _x = int(225 + _rad * math.sin(_a) - 18); _y = int(225 - _rad * math.cos(_a) - 20)
                scene += _parttext(_x, _y, 36, 40, _sz, "[CONFIGURATION.themeColor.0]", _ch, [], angle=int(round(_a_deg)), weight={"bedtime": "EXTRA_BOLD", "school": "BLACK"}.get(slug, "BOLD"), family="arcfont" if slug in ("bedtime", "downtime") else "facefont")
    clocks = ""
    if slug == "colorform":
        clocks = colorform_elements()
    for el in spec.get("digital", []):
        if slug in ("reveal", "colorform"): continue
        if slug == "weave" and el[0] in ("hh", "mm"):
            # Stock Tubes vertical clock is tabular: each digit sits
            # in its own cell, so a narrow '1' keeps the pair width.
            clocks += tab_digit_row(el[0], *el[1:6], el[6], cell=68); continue
        if slug == "bold_utility" and el[0] in ("hh", "mm"):
            # Stock stacked clock is tabular (see bold_digit_row).
            clocks += bold_digit_row(el[0], *el[1:6], el[6]); continue
        if slug in ("bedtime", "downtime", "school"):
            # Koru mode Clock is split (bedtimemode/downtimemode/
            # schoolmode main.css #hour-text/#separator-text/
            # #minute-text, 480 scaler -> 450): hour END at
            # 50%-25 -> 201, separator centred 50%-4 -> 221, minute
            # START at 50%+23 -> 247, baseline 60%-5 -> ink centre
            # measured at y218 on the stock previews.
            _msz, _mcol = el[5], el[6]
            _mwt = el[7] if len(el) > 7 else "BOLD"
            if slug == "school":
                # Stock School clock is 5-part tabular BitmapFont (traced):
                # 12/24h hour tens/ones, colon, minute tens/ones.
                _s_ht12 = f'<Condition><Expressions><Expression name="mht">[HOUR_1_12] &gt;= 10</Expression></Expressions><Compare expression="mht">{digit_part(10, 135, 97, 167, _msz, _mcol, "floor([HOUR_1_12]/10)")}</Compare></Condition>'
                _s_colon = _parttext(203, 135, 47, 167, _msz, _mcol, ":", [], bf=True)
                _s_mins = digit_part(250, 135, 97, 167, _msz, _mcol, "floor([MINUTE]/10)") + digit_part(347, 135, 97, 167, _msz, _mcol, "[MINUTE]%10")
                _s_12 = _s_ht12 + digit_part(107, 135, 97, 167, _msz, _mcol, "[HOUR_1_12]%10") + _s_colon + _s_mins
                _s_24 = digit_part(10, 135, 97, 167, _msz, _mcol, "floor([HOUR_0_23]/10)") + digit_part(107, 135, 97, 167, _msz, _mcol, "[HOUR_0_23]%10") + _s_colon + _s_mins
                clocks += f'<Condition><Expressions><Expression name="mq12">[IS_24_HOUR_MODE] == 0</Expression><Expression name="mq24">[IS_24_HOUR_MODE] == 1</Expression></Expressions><Compare expression="mq12">{_s_12}</Compare><Compare expression="mq24">{_s_24}</Compare></Condition>'
                continue
            clocks += dclock("hh", 11, 133, 190, 170, _msz, _mcol, weight=_mwt, ambient=True, align="END")
            clocks += _parttext(206, 133, 30, 170, _msz, _mcol, ":", [], weight=_mwt)
            clocks += dclock("mm", 247, 133, 192, 170, _msz, _mcol, weight=_mwt, ambient=True, align="START")
            continue
        if slug == "concentric" and el[0] in ("hh", "mm"):
            # concentric20: hour GoogleSans-Clock-500, minute 600 (main.css #hour-text/#minute-text)
            clocks += dclock(el[0], *el[1:6], el[6], weight="MEDIUM" if el[0] == "hh" else "BOLD", ambient=True); continue
        if slug == "active":
            clocks += dclock(*el, ambient=True, ambient_alpha=220); continue
        clocks += quad_elements(*el[1:], pad12=(slug in ("digital_bold", "create")), weight="BLACK" if slug=="digital_bold" else "BOLD", font_size=172 if slug=="digital_bold" else None) if el[0] == "quad" else dclock(*el, ambient=slug in ("adventure", "vista", "large_scale", "track", "concentric", "weave", "modular", "bold_utility", "expedition", "chronograph", "bedtime", "downtime", "school"), width="EXTRA_CONDENSED" if slug == "weave" else None)
    if slug == "create":
        stacked = clocks
        # Horizontal layout (horizontal_layout.defs): digit images
        # 100x180 -> 94x169, total w428 -> 401 from x21; month-date
        # @36 -> 34 at y88 -> 83 (bananafonts/main.css:244).
        # Horizontal row uses the same per-digit PartTexts as the
        # stacked quad (stock reuses the same digit images at
        # 100x180 -> 94x169), not a single DigitalClock.
        _hc = ["#FFA8E063", "#FFF6C177", "#FFF2994A", "#FFD96BD9"]
        _ht = digit_part(21, 140, 94, 169, 140, _hc[0], "floor([HOUR_1_12]/10)")
        _ht = (f'<Condition><Expressions><Expression name="hht">[HOUR_1_12] &gt;= 10</Expression></Expressions><Compare expression="hht">{_ht}</Compare></Condition>')
        _hrow = (_ht + digit_part(115, 140, 94, 169, 140, _hc[1], "[HOUR_1_12]%10")
                 + _parttext(209, 140, 32, 169, 140, "#FFFCEC96", ":", [])
                 + digit_part(241, 140, 94, 169, 140, _hc[2], "floor([MINUTE]/10)")
                 + digit_part(335, 140, 94, 169, 140, _hc[3], "[MINUTE]%10"))
        _hrow24 = (digit_part(21, 140, 94, 169, 140, _hc[0], "floor([HOUR_0_23]/10)")
                   + digit_part(115, 140, 94, 169, 140, _hc[1], "[HOUR_0_23]%10")
                   + _parttext(209, 140, 32, 169, 140, "#FFFCEC96", ":", [])
                   + digit_part(241, 140, 94, 169, 140, _hc[2], "floor([MINUTE]/10)")
                   + digit_part(335, 140, 94, 169, 140, _hc[3], "[MINUTE]%10"))
        _horiz_digits = (f'<Condition><Expressions><Expression name="hq12">[IS_24_HOUR_MODE] == 0</Expression><Expression name="hq24">[IS_24_HOUR_MODE] == 1</Expression></Expressions>'
                         f'<Compare expression="hq12">{_hrow}</Compare><Compare expression="hq24">{_hrow24}</Compare></Condition>')
        horiz = (_horiz_digits
                 + _parttext(150, 83, 150, 36, 34, "#FFFCEC96", "%s %s", ["[MONTH_S]", "[DAY_Z]"]))
        scene += quad_arc_slots("createArc", "#FFFCEC96")
        scene += (f'<ListConfiguration id="layout"><ListOption id="stacked"><Group name="createStacked" x="0" y="0" width="450" height="450">{stacked}</Group></ListOption>'
                  f'<ListOption id="horizontal"><Group name="createHorizontal" x="0" y="0" width="450" height="450">{horiz}</Group></ListOption></ListConfiguration>')
    elif slug == "modular":
        scene += clocks  # stock default layout only
    elif slug == "weave":
        _horiz = dclock("hh:mm", 25, 140, 400, 169, 140, "#FFC6FF00")
        # Declared default is digital (the digital_vertical layout
        # the stock preview depicts); analog and horizontal are the
        # other ListConfiguration options, in declared order.
        scene += (f'<ListConfiguration id="layout"><ListOption id="analog"><Group name="weaveAnalog" x="0" y="0" width="450" height="450">{analogclock(spec)}</Group></ListOption>'
                  f'<ListOption id="digital"><Group name="weaveDigital" x="0" y="0" width="450" height="450">{clocks}</Group></ListOption>'
                  f'<ListOption id="horizontal"><Group name="weaveHorizontal" x="0" y="0" width="450" height="450">{_horiz}</Group></ListOption></ListConfiguration>')
    elif slug == "colorform":
        # BananaFonts layouts (bananafonts main.view): stacked digits
        # (existing quad bitmaps) + horizontal HH:MM row with
        # month-date above (horizontal_layout.defs, main.css:236-244).
        # Horizontal row reuses the goo bitmap digits (94x169, like
        # Create's horizontal row) with two goo colon dots; the
        # month-date sits above and the bulb slot (Scene-level,
        # content gated to this layout) sits below the row.
        def _hdg(x, expr):
            _e = ""; _c = ""
            for _v in range(10):
                _nm = f"hd{_v}_{x}"
                _e += f'<Expression name="{_nm}">{expr} == {_v}</Expression>'
                _c += f'<Compare expression="{_nm}"><PartImage x="{x}" y="140" width="94" height="169"><Image resource="digit_t_{_v}"/></PartImage></Compare>'
            return f'<Condition><Expressions>{_e}</Expressions>{_c}</Condition>'
        _ht_h = _hdg(21, "floor([HOUR_1_12]/10)")
        _ht_h = f'<Condition><Expressions><Expression name="cfhht">[HOUR_1_12] &gt;= 10</Expression></Expressions><Compare expression="cfhht">{_ht_h}</Compare></Condition>'
        _colon = ('<PartDraw x="209" y="185" width="32" height="80"><Ellipse x="8" y="0" width="16" height="16"><Fill color="#FFF6C177"/></Ellipse>'
                  '<Ellipse x="8" y="64" width="16" height="16"><Fill color="#FF7ED3E8"/></Ellipse></PartDraw>')
        _hrow = (_ht_h + _hdg(115, "[HOUR_1_12]%10") + _colon + _hdg(241, "floor([MINUTE]/10)") + _hdg(335, "[MINUTE]%10"))
        _hrow24 = (_hdg(21, "floor([HOUR_0_23]/10)") + _hdg(115, "[HOUR_0_23]%10") + _colon + _hdg(241, "floor([MINUTE]/10)") + _hdg(335, "[MINUTE]%10"))
        _horiz = (f'<Condition><Expressions><Expression name="cfq12">[IS_24_HOUR_MODE] == 0</Expression><Expression name="cfq24">[IS_24_HOUR_MODE] == 1</Expression></Expressions>'
                  f'<Compare expression="cfq12">{_hrow}</Compare><Compare expression="cfq24">{_hrow24}</Compare></Condition>'
                  + _parttext(150, 83, 150, 36, 34, "#FFF2994A", "%s %s", ["[MONTH_S]", "[DAY_Z]"]))
        scene += (f'<ListConfiguration id="layout"><ListOption id="stacked"><Group name="colorformStacked" x="0" y="0" width="450" height="450">{clocks + colorform_stacked_art()}</Group></ListOption>'
                  f'<ListOption id="horizontal"><Group name="colorformHorizontal" x="0" y="0" width="450" height="450">{_horiz}</Group></ListOption></ListConfiguration>')
    elif slug == "arts_culture":
        # Diagonal digit arc (stock): four single digits rotated along a
        # falling diagonal, pale green -> pale blue. TimeText/PartText
        # angle is in the v4 XSD (clock/timeText.xsd, abstractPartType);
        # hour-tens is conditional like the quad faces.
        _ad = []
        _ht = digit_part(320, 2, 62, 72, 54, "#FFCDE8A0", "floor([HOUR_1_12]/10)").replace("<PartText ", '<PartText angle="-24" ', 1)  # orig centre (309,41)@450, textArc hour start24
        _ad.append(f'<Condition><Expressions><Expression name="aht">[HOUR_1_12] &gt;= 10</Expression></Expressions><Compare expression="aht">{_ht}</Compare></Condition>')
        _ad.append(digit_part(352, 36, 62, 72, 54, "#FFC8EBA8", "[HOUR_1_12]%10").replace("<PartText ", '<PartText angle="-12" ', 1))  # orig centre (350,79)
        _ad.append(digit_part(378, 76, 62, 72, 54, "#FFA8DCD8", "floor([MINUTE]/10)").replace("<PartText ", '<PartText angle="16" ', 1))  # orig centre (392,108), minute start51
        _ad.append(digit_part(386, 128, 62, 72, 54, "#FF9FD4E8", "[MINUTE]%10").replace("<PartText ", '<PartText angle="36" ', 1))  # orig centre (408,178)
        amb = (dclock("hh", 45, 10, 360, 215, 211, "#FFCDE8A0") + dclock("mm", 45, 220, 360, 215, 211, "#FF9FD4E8"))
        scene += (f'<Group name="artsInteractive" x="0" y="0" width="450" height="450"><Variant mode="AMBIENT" target="alpha" value="0"/>{"".join(_ad)}</Group>'
                  f'<Group name="artsAmbient" x="0" y="0" width="450" height="450" alpha="0"><Variant mode="AMBIENT" target="alpha" value="255"/>{amb}</Group>')
    elif slug == "track":
        # Stacked is the default layout (id_track_2_layout_main_tracker, jtb.java case5 -> jtc.k(1)); linear is tracker_2/double (jtc.k(2)).
        _linear = (dclock("hh", 77, 181, 122, 89, 99, "#FFDEFFCE", ambient=True) + dclock("mm", 251, 181, 122, 89, 99, "#FF7FF0FF", ambient=True)
                   + _parttext(210, 181, 30, 89, 99, "#FF7FF0FF", ":", []))
        scene += (f'<ListConfiguration id="layout"><ListOption id="stacked"><Group name="trackStacked" x="0" y="0" width="450" height="450">{clocks}</Group></ListOption>'
                  f'<ListOption id="linear"><Group name="trackLinear" x="0" y="0" width="450" height="450">{_linear}</Group></ListOption></ListConfiguration>')
        # Tracker slots stay at scene level (XSD); their content
        # is layout-conditioned inside each Complication (see
        # _track_slot), so stacked renders the single perimeter
        # tracker and linear the dual left/right pair.
        scene += track_arc_slot() + track_dual_slots()
    else:
        scene += clocks
    scene += audit_extras(slug)
    if spec.get("prime"):
        scene += prime_elements() + prime_slot()
    if slug == "time_in_time":
        # Middle bubble is the stock date bubble: dark disc, month over
        # day, small calendar glyph above. Live date sources express it
        # directly, replacing the former date complication slot.
        scene += ('<PartDraw x="305" y="170" width="110" height="110"><Ellipse x="0" y="0" width="110" height="110"><Fill color="#FF1E181C"/></Ellipse></PartDraw>')
        scene += ('<PartDraw x="348" y="182" width="24" height="20"><Rectangle x="0" y="4" width="24" height="16"><Stroke color="#FFF48FB1" thickness="2"/></Rectangle><Line startX="4" startY="0" endX="4" endY="8"><Stroke color="#FFF48FB1" thickness="2"/></Line><Line startX="20" startY="0" endX="20" endY="8"><Stroke color="#FFF48FB1" thickness="2"/></Line></PartDraw>')
        scene += _parttext(305, 204, 110, 30, 26, "#FFFFFFFF", "%s", ["[MONTH_S]"])
        scene += _parttext(305, 232, 110, 40, 34, "#FFFFFFFF", "%s", ["[DAY_Z]"])
    if slug == "rotation":
        scene += rotation_index_disc()
    if slug == "ink":
        for _lab, _nx, _ny, _nw in [("12", 115, -4, 220), ("3", 351, 192, 140), ("6", 155, 388, 140), ("9", -41, 192, 140)]:
            scene += _parttext(_nx, _ny, _nw, 66, 36, "#FFC8CCD2", _lab, [])
    if spec["mode"] in ("analog", "hybrid"):
        scene += analogclock(spec)
    if slug == "rotation":
        scene += rotation_text()
    if slug in ("pilot_bold", "analog_bold", "pilot"):
        _dx, _dy, _dw, _dh = DATEWIN[slug]
        _dcol = "[CONFIGURATION.themeColor.1]" if slug == "analog_bold" else "#FFFFFFFF"
        scene += _parttext(_dx, _dy, _dw, _dh, 32 if slug in ("pilot", "pilot_bold") else 40, _dcol, "%s", ["[DAY_Z]"])
    if slug == "modular":
        # Stock: weekday plain, day number alone in the pill.
        scene += _parttext(139, 52, 84, 38, 26, "#FFE8EAED", "%s", ["[DAY_OF_WEEK_S]"], align="END")
        scene += _parttext(231, 52, 49, 38, 26, "#FFE8EAED", "%s", ["[DAY_Z]"])
    if slug == "bold_utility":
        # Live seconds circle (stock Clock#second-digits circle,
        # fill color-d at 20%): a live PartDraw, not bg art.
        scene += ('<PartDraw x="296" y="179" width="91" height="91"><Ellipse x="0" y="0" width="91" height="91"><Fill color="#33D9F99D"/></Ellipse></PartDraw>')
        scene += datetext(57, 205, 213, 40, "#FF7286E4")  # orig THU glyph (114,134,228)
    if slug == "large_scale":
        pass  # Stock Accessible default Circular layout has 1 bulb slot only; no simultaneous top-linear slot.
    if slug == "reveal":
        # Live backing rect (stock simple-rect, live because its
        # opacity follows the tap show/hide state; WFF has no tap
        # source, so it stays at the shown opacity).
        scene += ('<PartDraw x="124" y="130" width="203" height="190"><RoundRectangle x="0" y="0" width="203" height="190" cornerRadiusX="47" cornerRadiusY="47"><Fill color="#FF1C1F23"/></RoundRectangle></PartDraw>')
        scene += datetext(176, 145, 101, 22, "#FFE8EAED")
        _pill = lambda x, y, w, h, r: (f'<PartDraw x="{x}" y="{y}" width="{w}" height="{h}"><RoundRectangle x="0" y="0" width="{w}" height="{h}" cornerRadiusX="{r}" cornerRadiusY="{r}"><Fill color="#FF455263"/></RoundRectangle></PartDraw>')
        _linear = (dclock("hh:mm", 25, 172, 400, 95, 75, "#FFFFFFFF") + _pill(191, 271, 64, 34, 17)
                   + _parttext(191, 271, 64, 34, 22, "#FFA7C6FA", "%s", ["[SECOND_Z]"], ambient=0))
        _stacked = (dclock("hh", 144, 184, 84, 62, 56, "#FFFFFFFF") + dclock("mm", 144, 240, 84, 62, 56, "#FFFFFFFF")
                    + _pill(240, 189, 64, 105, 32)
                    + _parttext(240, 224, 64, 40, 30, "#FFA7C6FA", "%s", ["[SECOND_Z]"], ambient=0))
        scene += (f'<Condition><Expressions><Expression name="isStacked">[CONFIGURATION.layout.0] == \'stacked\'</Expression></Expressions>'
                  f'<Compare expression="isStacked">{_stacked}</Compare><Default>{_linear}</Default></Condition>')
    if slug == "bedtime":
        # Stock bottom complication is curved arc text (Koru
        # complication-0, TextArc at the bottom rim). WFF v4 XSD
        # (group/part/text/textCircularElement.xsd) supports
        # TextCircular inside a Complication, and BoundingArc is a
        # valid slot bound (complication/boundingElement.xsd), so
        # the curved editable slot is expressible; only the stock
        # alarm glyph/provider has no WFF data source.
        # Stock complication-0: textArc @32, radius 50%-6 of the face
        # (bedtimemode/main.css:11-13, widgets/complication.css:344).
        _circ = ('<PartText x="0" y="0" width="400" height="400"><TextCircular centerX="200" centerY="200" width="252" height="252" '
                 'startAngle="208" endAngle="152" direction="COUNTER_CLOCKWISE" align="CENTER">'
                 '<Font family="facefont" size="24" weight="BOLD" color="[CONFIGURATION.themeColor.0]">'
                 '<Template><![CDATA[%s]]><Parameter expression="[COMPLICATION.TEXT]"/></Template></Font></TextCircular></PartText>')
        _bicon2 = ('<PartImage x="138" y="306" width="30" height="30"><Variant mode="AMBIENT" target="alpha" value="170"/>'
                  '<Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]"/></PartImage>')
        _bicon = ('<PartImage x="182" y="322" width="36" height="36"><Variant mode="AMBIENT" target="alpha" value="170"/>'
                  '<Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]"/></PartImage>')
        _btrack = ('<PartDraw x="0" y="0" width="400" height="400"><Arc centerX="200" centerY="200" width="252" height="252" startAngle="152" endAngle="208"><Stroke color="#33FFFFFF" thickness="6" cap="ROUND"/></Arc></PartDraw>')
        scene += (f'<ComplicationSlot slotId="bedtimeArc" x="25" y="25" width="400" height="400" supportedTypes="SHORT_TEXT LONG_TEXT MONOCHROMATIC_IMAGE SMALL_IMAGE">'
                  f'<DefaultProviderPolicy defaultSystemProvider="EMPTY" defaultSystemProviderType="SHORT_TEXT"/>'
                  f'<BoundingArc centerX="200" centerY="200" width="252" height="252" thickness="36" startAngle="152" endAngle="208"/>'
                  f'<Complication type="SHORT_TEXT">{_btrack}{_bicon2}{_circ}</Complication><Complication type="LONG_TEXT">{_btrack}{_bicon2}{_circ}</Complication>'
                  f'<Complication type="MONOCHROMATIC_IMAGE">{_bicon}</Complication><Complication type="SMALL_IMAGE">{_bicon}</Complication></ComplicationSlot>')
    if slug in ("downtime", "school"):
        # Original linear complication centred at 50%/30% (480 scaler).
        scene += box_slot(slug, 112, 118, 226, 40, "STEP_COUNT", color="[CONFIGURATION.themeColor.0]")
        if slug == "downtime":
            _dcirc = ('<PartText x="0" y="0" width="400" height="400"><TextCircular centerX="200" centerY="200" width="262" height="262" '
                      'startAngle="208" endAngle="152" direction="COUNTER_CLOCKWISE" align="CENTER">'
                      '<Font family="facefont" size="26" weight="BOLD" color="[CONFIGURATION.themeColor.0]">'
                      '<Template><![CDATA[%s]]><Parameter expression="[COMPLICATION.TEXT]"/></Template></Font></TextCircular></PartText>')
            _dtrack = ('<PartDraw x="0" y="0" width="400" height="400"><Arc centerX="200" centerY="200" width="262" height="262" startAngle="152" endAngle="208"><Stroke color="#33FFFFFF" thickness="6" cap="ROUND"/></Arc></PartDraw>')
            scene += (f'<ComplicationSlot slotId="downtimeArc" x="25" y="25" width="400" height="400" supportedTypes="SHORT_TEXT LONG_TEXT">'
                      f'<DefaultProviderPolicy defaultSystemProvider="EMPTY" defaultSystemProviderType="SHORT_TEXT"/>'
                      f'<BoundingArc centerX="200" centerY="200" width="262" height="262" thickness="36" startAngle="152" endAngle="208"/>'
                      f'<Complication type="SHORT_TEXT">{_dtrack}{_dcirc}</Complication><Complication type="LONG_TEXT">{_dtrack}{_dcirc}</Complication></ComplicationSlot>')
        if slug == "school":
            _scirc = ('<PartText x="0" y="0" width="400" height="400"><TextCircular centerX="200" centerY="200" width="246" height="246" '
                      'startAngle="208" endAngle="152" direction="COUNTER_CLOCKWISE" align="CENTER">'
                      '<Font family="facefont" size="24" weight="BOLD" color="[CONFIGURATION.themeColor.0]">'
                      '<Template><![CDATA[%s]]><Parameter expression="[COMPLICATION.TEXT]"/></Template></Font></TextCircular></PartText>')
            _strack = ('<PartDraw x="0" y="0" width="400" height="400"><Arc centerX="200" centerY="200" width="374" height="374" startAngle="152" endAngle="208"><Stroke color="#33FFFFFF" thickness="6" cap="ROUND"/></Arc></PartDraw>')
            scene += (f'<ComplicationSlot slotId="nameArc" x="25" y="25" width="400" height="400" supportedTypes="SHORT_TEXT LONG_TEXT">'
                      f'<DefaultProviderPolicy defaultSystemProvider="EMPTY" defaultSystemProviderType="SHORT_TEXT"/>'
                      f'<BoundingArc centerX="200" centerY="200" width="380" height="380" thickness="36" startAngle="152" endAngle="208"/>'
                      f'<Complication type="SHORT_TEXT">{_strack}{_scirc}</Complication><Complication type="LONG_TEXT">{_strack}{_scirc}</Complication></ComplicationSlot>')
    if slug in ("field",):
        scene += (
            '<Group name="dateStamp" x="150" y="294" width="150" height="44">'
            '<PartText x="0" y="2" width="90" height="40"><Variant mode="AMBIENT" target="alpha" value="180"/><Text align="END"><Font family="facefont" size="30" weight="BOLD" color="#FFFFBDF8"><Template>%s<Parameter expression="[DAY_OF_WEEK_S]"/></Template></Font></Text></PartText>'
            '<PartDraw x="96" y="5" width="44" height="34"><Variant mode="AMBIENT" target="alpha" value="0"/><RoundRectangle x="0" y="0" width="44" height="34" cornerRadiusX="9" cornerRadiusY="9"><Fill color="#33FFBDF8"/></RoundRectangle></PartDraw>'
            '<PartText x="96" y="2" width="44" height="40"><Variant mode="AMBIENT" target="alpha" value="180"/><Text align="CENTER"><Font family="facefont" size="28" weight="BOLD" color="#FFFFBDF8"><Template>%s<Parameter expression="[DAY_Z]"/></Template></Font></Text></PartText>'
            '</Group>'
        )
    if slug == "adventure":
        scene += _parttext(61, 214, 53, 24, 19, "#FFE8EAED", "%s", ["[DAY_OF_WEEK_S]"])
        scene += _parttext(312, 214, 77, 24, 19, "#FFE8EAED", "%s %s", ["[MONTH_S]", "[DAY_Z]"])
        scene += _parttext(145, 214, 138, 24, 19, "#FFE8EAED", "DIGITAL MODE", [])
    if slug == "expedition":
        # Divider row (Koru y=227/456 -> 224/450): month | weekday | day.
        # The original left pill is "<zone>-AM/PM"; WFF has no zone-name
        # source, so the month takes that pill instead of a fake zone.
        scene += _parttext(292, 182, 40, 30, 22, "#FF202124", "%s", ["[AMPM_STRING_SHORT]"])
        scene += _parttext(89, 204, 100, 40, 22, "#FFE8EAED", "%s-%s", ["[TIMEZONE_ABB]", "[AMPM_STRING_SHORT]"])
        scene += _parttext(175, 204, 100, 40, 22, "#FFE8EAED", "%s", ["[DAY_OF_WEEK_S]"])
        scene += _parttext(261, 204, 100, 40, 22, "#FFE8EAED", "%s %s", ["[MONTH_S]", "[DAY_Z]"])
        # Sweep second dot (stock SweepSecondHand: fg r5 in bg r10 at r152/456 -> r150/450).
        # Digital styles (stock preview = digital) have no analog
        # hour/minute hands; only this second dot moves.
        scene += ('<Group id="expSec" name="expSec" x="0" y="0" width="450" height="450" pivotX="0.5" pivotY="0.5"><Transform target="angle" value="[SECOND] * 6"/>'
                  '<PartDraw x="215" y="65" width="20" height="20"><Ellipse x="0" y="0" width="20" height="20"><Fill color="#80C5FE4B"/></Ellipse>'
                  '<Ellipse x="5" y="5" width="10" height="10"><Fill color="#FFC5FE4B"/></Ellipse></PartDraw></Group>')
        # Curved bottom arc complication (stock complication-8:
        # 52.4% of 456 -> 236px, TextCircular like the proven bedtime arc)
        _ecirc = ('<PartText x="0" y="0" width="236" height="236"><TextCircular centerX="118" centerY="118" width="190" height="190" '
                  'startAngle="324" endAngle="36" direction="CLOCKWISE" align="CENTER">'
                  '<Font family="facefont" size="22" weight="BOLD" color="#FFE8EAED">'
                  '<Template><![CDATA[%s]]><Parameter expression="[COMPLICATION.TEXT]"/></Template></Font></TextCircular></PartText>')
        # Top local-time pill (stock: globe + zone time at top centre).
        scene += box_slot("toptime", 150, 90, 150, 38, "EMPTY", color="#FFE8EAED")
        _etrack = ('<PartDraw x="0" y="0" width="236" height="236"><Arc centerX="118" centerY="118" width="190" height="190" startAngle="324" endAngle="396"><Stroke color="#33FFFFFF" thickness="6" cap="ROUND"/></Arc></PartDraw>')
        scene += (f'<ComplicationSlot slotId="arc8" x="107" y="107" width="236" height="236" supportedTypes="SHORT_TEXT LONG_TEXT">'
                  f'<DefaultProviderPolicy defaultSystemProvider="EMPTY" defaultSystemProviderType="SHORT_TEXT"/>'
                  f'<BoundingArc centerX="118" centerY="118" width="190" height="190" thickness="36" startAngle="324" endAngle="36"/>'
                  f'<Complication type="SHORT_TEXT">{_etrack}{_ecirc}</Complication><Complication type="LONG_TEXT">{_etrack}{_ecirc}</Complication></ComplicationSlot>')
    if slug == "chronograph":
        # Centre stack: date above the hands' centre, digital time just
        # below it, weather complication text under that (Koru centre
        # container at 50%-88 with date -30 / time -14 offsets).
        scene += _parttext(140, 92, 170, 34, 24, "#FF485246", "%s %s", ["[MONTH_S]", "[DAY_Z]"])  # stock date ink centre y109
        scene += _parttext(272, 122, 62, 44, 30, "#FF485246", "%s", ["[AMPM_STRING_SHORT]"], align="START")
        scene += box_slot("wx", 170, 160, 111, 19, "EMPTY", color="#FF202124")
        # Subdials in the default (time) mode: left/right are the
        # chronograph elapsed hands at rest (pointing up; WFF has no
        # stopwatch source, so they stay at zero), bottom is the
        # wall-clock second hand. Chrono-mode sweep/timer/buttons
        # have no WFF equivalent and are not drawn.
        scene += subdial_hand(124, 225, "0")
        scene += subdial_hand(326, 225, "0")
        scene += subdial_hand(225, 326, "[SECOND] * 6")
    if slug == "arts_culture":
        # Portrait layout (456 -> 450): month/day stacked at left centre,
        # weekday at right centre; artwork and arc time sit in bg/clocks.
        scene += _parttext(39, 176, 52, 28, 24, "#FFBFE8F5", "%s", ["[MONTH_S]"], align="END")
        scene += _parttext(39, 200, 52, 28, 24, "#FFBFE8F5", "%s", ["[DAY_Z]"], align="END")
        scene += _parttext(353, 266, 72, 28, 24, "#FFC8E88A", "%s", ["[DAY_OF_WEEK_S]"], align="START")
        scene += _parttext(199, 395, 50, 36, 28, "#FF6E7A54", "&", [])
    if slug == "corsa":
        # RushHour (480x0.9375): hours-ring current hour @34 color-b in
        # the 155,308,130 ring -> 145,289,122 @32 (main.css:368,339);
        # current-second rect 448,50%,60x44 @28 color-b -> 392,204,56x41
        # @26 (main.css:175,179); date container 228,304,76x98 day @28
        # color-b over date @36 color-d -> 214,285,71x92 (main.css:190-200).
        # Rotating hour disc (stock hours-ring centre 155,308 @480
        # -> centre 145,289, 122px box at 84,228): the disc PartImage counter-rotates with the
        # hour angle so the current hour numeral stays at the top
        # marker; the centre text shows the same hour as a value.
        scene += ('<PartImage x="84" y="228" width="122" height="122" pivotX="0.5" pivotY="0.5">'
                  '<Variant mode="AMBIENT" target="alpha" value="150"/><Transform target="angle" value="0 - [HOUR_ANGLE]"/><Image resource="hour_disc"/></PartImage>')
        # Rotating seconds bezel (stock SweepSecondHand digits
        # 00..58 at the rim, max-angle -360): full-face PartImage
        # counter-rotating with the second hand, hidden in ambient.
        scene += ('<PartImage x="0" y="0" width="450" height="450" pivotX="0.5" pivotY="0.5">'
                  '<Variant mode="AMBIENT" target="alpha" value="0"/><Transform target="angle" value="0 - [SECOND] * 6"/><Image resource="sec_bezel"/></PartImage>')
        scene += digit_part(84, 228, 122, 122, 32, "#FFB6D7FC", "[HOUR_1_12]")
        scene += ('<PartDraw x="392" y="204" width="56" height="41"><RoundRectangle x="0" y="0" width="56" height="41" cornerRadiusX="20" cornerRadiusY="20"><Fill color="#FF3A3A42"/></RoundRectangle></PartDraw>'
                  + _parttext(392, 204, 56, 41, 26, "#FFB6D7FC", "%s", ["[SECOND_Z]"], ambient=0))
        scene += '<PartDraw x="214" y="321" width="71" height="56"><RoundRectangle x="0" y="0" width="71" height="56" cornerRadiusX="24" cornerRadiusY="24"><Fill color="#FF343046"/></RoundRectangle></PartDraw>'
        scene += _parttext(214, 285, 71, 30, 26, "#FFB6D7FC", "%s", ["[DAY_OF_WEEK_S]"])
        scene += _parttext(214, 321, 71, 56, 34, "#FF6E869C", "%s", ["[DAY_Z]"])
    if slug == "curry":
        # Centre stack (480 -> 450): numeric month-day, then the digital
        # time from SPEC below centre, then weather/complication text.
        scene += _parttext(140, 101, 170, 28, 26, "#FFF0795A", "%s-%s", ["[MONTH_Z]", "[DAY_Z]"])  # orig centre 115@450 (row profile)
        scene += _parttext(322, 128, 44, 30, 20, "#FFF0795A", "%s", ["[AMPM_STRING_SHORT]"])
        scene += box_slot("wx", 170, 156, 111, 26, "EMPTY", color="#FFF0795A", bulb="#FF3A241C")  # scanalog #complication-0 w118@480->111, orig centre 169@450
        # Perimeter arc complications (stock rim values), BoundingArc +
        # curved text like Adventure's proven pattern.
        # Quadrant arcs: start15 sweep60, arc container 466 arc-width16 @480 -> 450 (widgets/complication.css; scanalog/main.css ComplicationArc arc-width 16, textArc font24)
        for _aid, (_mid, _prov) in enumerate([(315, "EMPTY"), (45, "EMPTY"), (135, "EMPTY"), (225, "EMPTY")]):
            _flip = 90 < _mid < 270
            _a0, _a1 = (_mid + 30, _mid - 30) if _flip else (_mid - 30, _mid + 30)
            _dir = "COUNTER_CLOCKWISE" if _flip else "CLOCKWISE"
            _circ = (f'<PartText x="0" y="0" width="436" height="436"><TextCircular centerX="218" centerY="218" width="422" height="422" startAngle="{_a0}" endAngle="{_a1}" direction="{_dir}" align="CENTER">'
                     f'<Font family="facefont" size="24" weight="BOLD" color="#FFF0795A"><Template><![CDATA[%s]]><Parameter expression="[COMPLICATION.TEXT]"/></Template></Font></TextCircular></PartText>')
            # Track + progress are slot furniture: only inside the
            # <Complication> layouts below, never in bg.png.
            _s0, _s1 = min(_a0, _a1), max(_a0, _a1)
            _track = (f'<PartDraw x="0" y="0" width="436" height="436"><Arc centerX="218" centerY="218" width="422" height="422" startAngle="{_s0}" endAngle="{_s1}"><Stroke color="#FF4A251B" thickness="15" cap="ROUND"/></Arc>'
                      f'<Arc centerX="218" centerY="218" width="422" height="422" startAngle="{_s0}" endAngle="{_s1}"><Transform target="endAngle" value="{_s0} + ([COMPLICATION.RANGED_VALUE_VALUE] - [COMPLICATION.RANGED_VALUE_MIN]) * {_s1 - _s0} / clamp([COMPLICATION.RANGED_VALUE_MAX] - [COMPLICATION.RANGED_VALUE_MIN], 1, 1000000)"/><Stroke color="#FFF0795A" thickness="15" cap="ROUND"/></Arc></PartDraw>')
            scene += (f'<ComplicationSlot slotId="rim{_aid}" x="7" y="7" width="436" height="436" supportedTypes="SHORT_TEXT LONG_TEXT RANGED_VALUE GOAL_PROGRESS">'
                      f'<DefaultProviderPolicy defaultSystemProvider="{_prov}" defaultSystemProviderType="SHORT_TEXT"/>'
                      f'<BoundingArc centerX="218" centerY="218" width="422" height="422" thickness="15" startAngle="{_a0}" endAngle="{_a1}"/>'
                      f'<Complication type="SHORT_TEXT">{_track}{_circ}</Complication><Complication type="LONG_TEXT">{_track}{_circ}</Complication>'
                      f'<Complication type="RANGED_VALUE">{_track}{_circ}</Complication><Complication type="GOAL_PROGRESS">{_track}{_circ}</Complication></ComplicationSlot>')
    if slug == "adventure":
        scene += _parttext(201, 70, 48, 28, 19, "#FF202124", "%s", ["[AMPM_STRING_SHORT]"])
        # Perimeter arc complications: concentric with the face
        # (Jan iwq arcs; centre 225, textArc r183 at q8->19, progress
        # arc r190 on the bg track circle 35..415), full-face slots.
        for aid, (mid, ccw) in enumerate([(315, False), (45, False), (225, True), (135, True)]):
            a0, a1 = (mid + 28, mid - 28) if ccw else (mid - 28, mid + 28)
            direction = "COUNTER_CLOCKWISE" if ccw else "CLOCKWISE"
            circ = (f'<PartText x="0" y="0" width="450" height="450"><TextCircular centerX="225" centerY="225" width="366" height="366" '
                    f'startAngle="{a0}" endAngle="{a1}" direction="{direction}" align="CENTER">'
                    f'<Font family="facefont" size="19" weight="BOLD" color="[CONFIGURATION.themeColor.0]">'
                    f'<Template><![CDATA[%s]]><Parameter expression="[COMPLICATION.TEXT]"/></Template></Font></TextCircular></PartText>')
            circ_long = circ.replace("[COMPLICATION.TEXT]", "[COMPLICATION.TITLE]")
            _atrack = (f'<PartDraw x="0" y="0" width="450" height="450"><Arc centerX="225" centerY="225" width="380" height="380" startAngle="{mid - 28}" endAngle="{mid + 28}"><Stroke color="#33FFFFFF" thickness="5" cap="ROUND"/></Arc></PartDraw>')
            circ = _atrack + circ; circ_long = _atrack + circ_long
            _aprog = (f'<PartDraw x="0" y="0" width="450" height="450"><Arc centerX="225" centerY="225" width="380" height="380" startAngle="{mid - 28}" endAngle="{mid + 28}"><Stroke color="#33FFFFFF" thickness="5" cap="ROUND"/></Arc>'
                      f'<Arc centerX="225" centerY="225" width="380" height="380" startAngle="{mid - 28}" endAngle="{mid + 28}"><Transform target="endAngle" value="{mid - 28} + ([COMPLICATION.RANGED_VALUE_VALUE] - [COMPLICATION.RANGED_VALUE_MIN]) * 56 / clamp([COMPLICATION.RANGED_VALUE_MAX] - [COMPLICATION.RANGED_VALUE_MIN], 1, 1000000)"/><Stroke color="[CONFIGURATION.themeColor.0]" thickness="5" cap="ROUND"/></Arc></PartDraw>')
            scene += (f'<ComplicationSlot slotId="arc{aid}" x="0" y="0" width="450" height="450" supportedTypes="SHORT_TEXT LONG_TEXT RANGED_VALUE GOAL_PROGRESS">'
                      f'<DefaultProviderPolicy defaultSystemProvider="EMPTY" defaultSystemProviderType="SHORT_TEXT"/>'
                      f'<BoundingArc centerX="225" centerY="225" width="380" height="380" thickness="36" startAngle="{mid - 28}" endAngle="{mid + 28}"/>'
                      f'<Complication type="SHORT_TEXT">{circ}</Complication><Complication type="LONG_TEXT">{circ_long}</Complication><Complication type="RANGED_VALUE">{_aprog}{circ}</Complication><Complication type="GOAL_PROGRESS">{_aprog}{circ}</Complication></ComplicationSlot>')
    if slug == "colorform":
        pass  # stacked date/art lives in colorform_stacked_art(); horizontal date is in the horizontal group
    clock = "DIGITAL" if spec["mode"] == "digital" else "ANALOG"
    userconf = ""
    if slug == "reveal":
        userconf = ('\n  <UserConfigurations><ListConfiguration id="layout" displayName="Layout" defaultValue="linear">'
                    '<ListOption id="linear" displayName="Linear"/><ListOption id="stacked" displayName="Stacked"/>'
                    '</ListConfiguration></UserConfigurations>')
    elif spec.get("flavor_opts"):
        _opts = "".join(f'<ColorOption id="{oid}" displayName="{name}" colors="{col}"/>' for oid, name, col in spec["flavor_opts"])
        userconf = (f'\n  <UserConfigurations><ColorConfiguration id="themeColor" displayName="Color" defaultValue="{spec.get("flavor_default", spec["flavor_opts"][0][0])}">{_opts}'
                    f'</ColorConfiguration></UserConfigurations>')
    elif spec.get("flavor"):
        opts = "".join(f'<ColorOption id="{oid}" displayName="{name}" colors="{col}"/>' for oid, name, col in [
            ("radar", "Radar", "#FFEDFFAA"), ("submarine", "Submarine", "#FFE4E4E4"),
            ("cyborg", "Cyborg", "#FFD593FE"), ("sealab", "Sealab", "#FFAEDFFF"),
            ("thermal", "Thermal", "#FFF99586"), ("voltage", "Voltage", "#FF73E1A5"),
            ("ocean", "Ocean Research", "#FFB0F1D9")])
        userconf = (f'\n  <UserConfigurations><ColorConfiguration id="themeColor" displayName="Color" defaultValue="thermal">{opts}'
                    f'</ColorConfiguration></UserConfigurations>')
    if spec.get("layout"):
        lopts = {"create": [("stacked", "Stacked"), ("horizontal", "Horizontal")],
                 "track": [("stacked", "Stacked"), ("linear", "Linear")],
                 "weave": [("analog", "Analog"), ("digital", "Digital"), ("horizontal", "Horizontal")], "colorform": [("stacked", "Stacked"), ("horizontal", "Horizontal")]}[slug]
        opts = "".join(f'<ListOption id="{oid}" displayName="{name}"/>' for oid, name in lopts)
        decl = f'<ListConfiguration id="layout" displayName="Layout" defaultValue="{lopts[0][0]}">{opts}</ListConfiguration>'
        userconf = (f'\n  <UserConfigurations>{decl}</UserConfigurations>' if not userconf
                    else userconf.replace('</UserConfigurations>', decl + '</UserConfigurations>'))
    _bfonts = f'\n  {_bf_font_xml(slug)}' if slug in BF_FACES else ''
    _cmt = (f'Original WFF redraw matching stock active20 (COMPLICATIONS_LAYOUT_STYLES=Plus); own fonts/artwork.'
            if slug == "active" else
            f'Original WFF redraw matching the stock {slug} face layout; own fonts/artwork.')
    return (f'<?xml version="1.0"?>\n<!-- {_cmt} -->\n'
            f'<WatchFace width="450" height="450">\n  <Metadata key="CLOCK_TYPE" value="{clock}"/>\n  <Metadata key="PREVIEW_TIME" value="10:09:36"/>{userconf}{_bfonts}\n  <Scene backgroundColor="#FF000000">\n{scene}\n  </Scene>\n</WatchFace>\n')
def segment_hand_png(w, h, color, seg, shadow=None):
    # Only the top `seg` fraction of the bitmap is painted; the rest is
    # transparent, so the hand reads as a floating segment (Abstract).
    # shadow as in hand_png (HAND_SHADOW).
    from PIL import Image, ImageDraw
    s = 3
    img = Image.new("RGBA", (w * s, h * s), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    seg_h = max(6, int(h * seg))
    if shadow:
        from PIL import ImageFilter as _IF
        _sa, _sb, _sdx, _sdy = shadow
        _sh = Image.new("RGBA", (w * s, h * s), (0, 0, 0, 0)); _sd = ImageDraw.Draw(_sh)
        _sd.rounded_rectangle([_sdx * s, _sdy * s, w * s + _sdx * s, seg_h * s + _sdy * s], radius=(w // 2) * s, fill=(0, 0, 0, _sa))
        _sh = _sh.filter(_IF.GaussianBlur(_sb * s))
        img.paste(_sh, (0, 0), _sh); d = ImageDraw.Draw(img)
    d.rounded_rectangle([0, 0, w * s, seg_h * s], radius=(w // 2) * s, fill=C(color))
    return _png_bytes(img.resize((w, h)))
def dot_hand_png(w, h, color):
    from PIL import Image, ImageDraw
    img = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    r = w // 2
    d.ellipse([1, 1, w - 2, 2 * r - 1], fill=C(color))
    return _png_bytes(img)
def dial_layers(slug):
    # Split bg into a fixed base layer and a white accent layer that the
    # device tints with [CONFIGURATION.themeColor.0]. A pixel joins the
    # accent layer when its colour is within 95 of the face accent.
    from PIL import Image
    import io
    if slug in ("pilot", "pilot_bold"):
        # Traced dial layers are shipped bitmap assets (numerals/ticks
        # traced from the stock dial), not font renders: keep the
        # committed assets byte-identical across regenerations.
        _d = os.path.join(ROOT, slug, "src/main/res/drawable")
        _base_p, _dial_p = os.path.join(_d, "dial_base.png"), os.path.join(_d, "dial.png")
        if os.path.exists(_base_p) and os.path.exists(_dial_p):
            return open(_base_p, "rb").read(), open(_dial_p, "rb").read()
    spec = SPEC[slug]; accent = C(spec["dial_accent"])
    img = Image.open(io.BytesIO(bg_png(slug))).convert("RGBA")
    base = Image.new("RGBA", (450, 450), (0, 0, 0, 0)); dial = Image.new("RGBA", (450, 450), (0, 0, 0, 0))
    bp, dp = [], []
    for (r, g, b, a) in img.getdata():
        mx = max(r, g, b)
        if mx <= 10:
            bp.append((0,0,0,0)); dp.append((0,0,0,0)); continue
        dist = ((r-accent[0])**2 + (g-accent[1])**2 + (b-accent[2])**2) ** 0.5
        if dist < 95:
            bp.append((0,0,0,0)); dp.append((255,255,255, min(255, int(mx * 1.35))))
        else:
            bp.append((r,g,b,255)); dp.append((0,0,0,0))
    base.putdata(bp); dial.putdata(dp)
    return _png_bytes(base), _png_bytes(dial)
def hand_png(w, h, color, outline=False, outline_w=3, slot=0, shadow=False, slot_fill=None):
    # Rounded bar hand (tip at top), PNG bitmap: the Push validator
    # measures hand assets as bitmaps and does not find vectors.
    # slot>0 clears a centred longitudinal slot (stock Koru hands are
    # frames with an inner cut-out rect, e.g. chronograph HourHand
    # path inner rect 8 wide in a 20 wide hand, tubes inner 8 in 20).
    from PIL import Image, ImageDraw
    s = 3
    img = Image.new("RGBA", (w * s, h * s), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    col = C(color)
    # Outline and narrow (second) hands use the full spec width: an
    # inset shrank a 3px second hand to a 1px hairline. Solid hands
    # keep the historical 2px inset (their tips measured with it).
    inset = 0 if (outline or w < 8) else min(2, max(0, (w - 1) // 2))
    box = [inset * s, 2 * s, (w - inset) * s, (h - 2) * s]
    if shadow:
        # Stock Jan bold hands cast a soft offset shadow (visible in
        # the stock previews under the hour/minute hands).
        _sb = [box[0] + 3 * s, box[1] + 4 * s, box[2] + 3 * s, box[3] + 4 * s]
        d.rounded_rectangle(_sb, radius=max(1, (w // 2)) * s, fill=(0, 0, 0, 110))
    if outline:
        d.rounded_rectangle(box, radius=max(1, (w // 2)) * s, outline=col, width=max(1, outline_w) * s)
    else:
        d.rounded_rectangle(box, radius=max(1, (w // 2)) * s, fill=col)
    if slot:
        _sw = slot * s; _sx = (w * s - _sw) // 2
        if slot_fill:
            d.rounded_rectangle([_sx, int(h * 0.19) * s, _sx + _sw, (h - 8) * s], radius=_sw // 2, fill=C(slot_fill))
        else:
            img.paste((0, 0, 0, 0), (_sx, int(h * 0.19) * s, _sx + _sw, (h - 8) * s))
    return _png_bytes(img.resize((w, h)))
def _png_bytes(img, optimize=False):
    import io
    buf = io.BytesIO(); img.save(buf, format="PNG", optimize=optimize); return buf.getvalue()
def _ticks(d, color, r_out=212, major=26, minor=12, wmaj=5, wmin=2, rin_major=None, only_major=False):
    for m in range(60):
        if only_major and m % 5: continue
        is_major = m % 5 == 0
        ln = major if is_major else minor
        a = math.radians(m * 6 - 90)
        d.line([225 + (r_out - ln) * math.cos(a), 225 + (r_out - ln) * math.sin(a),
                225 + r_out * math.cos(a), 225 + r_out * math.sin(a)], fill=color, width=wmaj if is_major else wmin)
def _numerals(d, labels, dist=150, size=44, color=(255,255,255,255), rotate=False, weight=None, stroke=0, ry=None, stretch=1.0, dx=0, dy=0):
    for label, hour in labels:
        a = math.radians(hour * 30 - 90)
        x, y = 225 + dist * math.cos(a) + dx, 225 + (ry if ry is not None else dist) * math.sin(a) + dy
        if weight is not None and not rotate:
            _glyph_text(d, (x, y), label, size, color, weight=weight, stroke=stroke, stretch=stretch); continue
        if rotate:
            from PIL import Image, ImageDraw
            tile = Image.new("RGBA", (140, 90), (0, 0, 0, 0))
            td = ImageDraw.Draw(tile)
            _center_text(td, (70, 45), label, _font(size, weight=weight) if weight is not None else _font(size), color, stroke=stroke)
            _rcw = hour * 30
            if 90 < _rcw < 270: _rcw -= 180
            tile = tile.rotate(-_rcw, resample=Image.BICUBIC, expand=False)
            d._image.paste(tile, (int(x - 70), int(y - 45)), tile)
        else:
            _center_text(d, (x, y), label, _font(size), color)
def _tangential_label(d, text, radius, mid_deg, size, color):
    # A whole label rotated as one unit, top pointing radially out
    # (flipped on the lower half so it never reads upside down):
    # the stock bezel/inner numerals, as opposed to textArc strings.
    from PIL import Image, ImageDraw
    flip = 90 < (mid_deg % 360) < 270
    tile = Image.new("RGBA", (160, 90), (0, 0, 0, 0)); td = ImageDraw.Draw(tile)
    _center_text(td, (80, 45), text, _font(size), color)
    tile = tile.rotate(-(mid_deg + (180 if flip else 0)), resample=Image.BICUBIC, expand=True)
    a = math.radians(mid_deg - 90); x, y = 225 + radius * math.cos(a), 225 + radius * math.sin(a)
    d._image.paste(tile, (int(x - tile.width/2), int(y - tile.height/2)), tile)
_ARC_FONT_CACHE = {}
# Shipped arc instances (res/font/arcfont.ttf) for the mode faces whose
# live arc text uses a different Flex instance than the Clock font:
# (wght, wdth, ROND) at opsz18, matching _mode_arc_font's specs.
ARC_FONT = {"bedtime": (800, 90, 100), "downtime": (800, 120, 100)}
def _arc_font_bytes(slug):
    src = "/tmp/GoogleSansFlex.ttf"
    wght, wdth, rond = ARC_FONT[slug]
    if os.path.exists(src):
        try:
            import io
            from fontTools.ttLib import TTFont
            from fontTools.varLib.instancer import instantiateVariableFont
            from fontTools import subset as _subset
            font = TTFont(src)
            instantiateVariableFont(font, {"opsz": 18, "wdth": wdth, "wght": wght, "ROND": rond, "slnt": 0}, inplace=True)
            unicodes = list(range(0x20, 0x7F)) + [0xB0, 0xD7, 0x2013, 0x2014, 0x2019, 0x201C, 0x201D, 0x2026]
            opts = _subset.Options(layout_features="*", name_IDs="*", notdef_outline=True)
            st = _subset.Subsetter(options=opts); st.populate(unicodes=unicodes); st.subset(font)
            buf = io.BytesIO(); font.save(buf); return buf.getvalue()
        except Exception:
            pass
    shipped = os.path.join(ROOT, slug, "src", "main", "res", "font", "arcfont.ttf")
    if os.path.exists(shipped):
        return open(shipped, "rb").read()
    return open(os.path.join(ROOT, "fonts", _face_font_file(slug)), "rb").read()
def _mode_arc_font(slug, size):
    # Preview-only stock arc instances (Koru main.css textArc fonts:
    # bedtime 800_W90, downtime 800_W120, school 1000_W95, all
    # ROND100), instanced from the same variable source as the face
    # fonts. The device ships one family per face, so live arc text
    # keeps the Clock instance; only the bitmap preview separates
    # the arc instance, as the stock renderer does.
    key = (slug, size)
    if key in _ARC_FONT_CACHE: return _ARC_FONT_CACHE[key]
    font = None
    src = "/tmp/GoogleSansFlex.ttf"
    specs = {"bedtime": (800, 90, 100), "downtime": (800, 120, 100), "school": (1000, 95, 100)}
    if slug in specs and os.path.exists(src):
        try:
            import io
            from fontTools.ttLib import TTFont
            from fontTools.varLib.instancer import instantiateVariableFont
            from PIL import ImageFont
            wght, wdth, rond = specs[slug]
            f = TTFont(src)
            instantiateVariableFont(f, {"opsz": 18, "wdth": wdth, "wght": wght, "ROND": rond, "slnt": 0}, inplace=True)
            buf = io.BytesIO(); f.save(buf); buf.seek(0)
            font = ImageFont.truetype(buf, size)
        except Exception:
            font = None
    if font is None: font = _font(size)
    _ARC_FONT_CACHE[key] = font
    return font

def _arc_text(d, text, radius, mid_deg, size, color, flip=False, spacing=1.0, weight=None, stroke=0, cy=225, font=None, letter_spacing=0, advance=True, cx=225):
    from PIL import Image, ImageDraw
    total = len(text) * size * 0.74 * spacing
    step = math.degrees(total / radius) / max(len(text), 1)
    # Advance-based placement (stock textArc lays glyphs out by
    # advance + letter-spacing, not by uniform angle per character):
    # used when a real font is passed, so wide W/M and narrow I take
    # their own arc length.
    _angs = None
    if font is not None and advance:
        _adv = [font.getlength(ch) + letter_spacing for ch in text]
        _tot = sum(_adv) - letter_spacing
        _angs = []
        _s = -_tot / 2
        for _a in _adv:
            _c = _s + (_a - letter_spacing) / 2
            _angs.append(mid_deg + math.degrees(_c / radius) * (-1 if flip else 1))
            _s += _a
    for i, ch in enumerate(text):
        ang = _angs[i] if _angs else mid_deg + (i - (len(text) - 1) / 2) * step * ( -1 if flip else 1)
        a = math.radians(ang - 90)
        x, y = cx + radius * math.cos(a), cy + radius * math.sin(a)
        tile = Image.new("RGBA", (90, 90), (0, 0, 0, 0))
        td = ImageDraw.Draw(tile)
        _center_text(td, (45, 45), ch, font if font else (_font(size, weight=weight) if weight else _font(size)), color, stroke=stroke)
        tile = tile.rotate(-(ang + (180 if flip else 0)), resample=Image.BICUBIC, expand=True)
        d._image.paste(tile, (int(x - tile.width/2), int(y - tile.height/2)), tile)
def _slot(d, x, y, s, ring=(255,255,255,255), fillc=(0,0,0,255), width=7):
    d.ellipse([x, y, x + s, y + s], fill=fillc)
    if ring: d.arc([x, y, x + s, y + s], -60, 240, fill=ring, width=width)
def ring_png(kind):
    # Transparent rotating ring for Concentric: minute ring (numerals
    # at r122 + ticks) or second ring (numerals at r195 + outer ticks),
    # drawn at angle 0; live rotation comes from the PartImage Transform.
    from PIL import Image, ImageDraw
    img = Image.new("RGBA", (450, 450), (0, 0, 0, 0))
    d = ImageDraw.Draw(img); d._image = img
    if kind == "ring_min":
        _ticks(d, (98,110,124,255), r_out=140, major=10, minor=6)
    else:
        _ticks(d, (98,110,124,255), r_out=222, major=14, minor=7)
    return _png_bytes(img)
K1_BG_ANNULUS = {}  # traced annulus mosaic disabled; _k1_mosaic data not in tree
def _traced_bg(slug, img):
    # OWNER RULE: no traced dial overlay.  Traced stock dials baked
    # complication slot discs/rings/interiors into bg.png; the live
    # dial keeps only non-complication art and slot furniture lives
    # only inside <Complication> layouts (provider-rendered).
    return img
def _slot_zones(slug):
    # Every ComplicationSlot zone in the face's live XML, as
    # (kind, geometry) in 450-canvas coordinates.  Read from the XML
    # on disk (main() writes watchface.xml before bg.png); fall back
    # to generating it in memory.
    import xml.etree.ElementTree as _ET
    _xml_path = os.path.join(ROOT, slug, "src/main/res/raw/watchface.xml")
    if os.path.exists(_xml_path):
        _root = _ET.parse(_xml_path).getroot()
    else:
        _face = next((f for f in FACES if f[0] == slug), (slug, slug, False, "#FFFFFFFF"))
        _root = _ET.fromstring(watchface(_face[0], _face[2], _face[3]))
    zones = []
    for _slot in _root.iter("ComplicationSlot"):
        _sx, _sy = float(_slot.get("x", 0)), float(_slot.get("y", 0))
        _oval = _slot.find("BoundingOval"); _box = _slot.find("BoundingBox"); _arc = _slot.find("BoundingArc")
        if _oval is not None:
            zones.append(("oval", (_sx + float(_oval.get("x", 0)), _sy + float(_oval.get("y", 0)), float(_oval.get("width", 0)), float(_oval.get("height", 0)))))
        elif _box is not None:
            zones.append(("box", (_sx + float(_box.get("x", 0)), _sy + float(_box.get("y", 0)), float(_box.get("width", 0)), float(_box.get("height", 0)))))
        elif _arc is not None:
            zones.append(("arc", (_sx + float(_arc.get("centerX", 0)), _sy + float(_arc.get("centerY", 0)), float(_arc.get("width", 0)), float(_arc.get("thickness", 10)), float(_arc.get("startAngle", 0)), float(_arc.get("endAngle", 360)))))
        else:
            zones.append(("box", (_sx, _sy, float(_slot.get("width", 0)), float(_slot.get("height", 0)))))
    return zones
def _clear_slot_zones(slug, img):
    # No clearing: the dial's own art (rim arcs, tick rings, gradients,
    # painting texture) is drawn straight through every slot zone, so
    # an EMPTY slot shows the uninterrupted dial and a populated slot's
    # disc (painted only by its <Complication> layout) sits on top of
    # it.  Painting a black ellipse/arc over the zone was masking, not
    # solving: it left a visible disc outline and cut rim arcs at the
    # zone edge.  Slot furniture never enters bg.png because the dial
    # branches below simply do not draw it there.  Verified by
    # audit_bg_slots.py (zero disc outlines in slot zones).
    return img
def bg_png(slug):
    from PIL import Image, ImageDraw
    _FONT_SLUG[0] = slug
    if slug in ELEMENT_BLACK_BG:
        return _png_bytes(Image.new("RGBA", (450, 450), (0, 0, 0, 255)), optimize=(slug in N2_FACES))
    if slug in ("arts_culture", "ink"):
        # Dial artwork is a shipped bitmap painting/pool asset:
        # keep the committed asset byte-identical across regenerations.
        _asset = os.path.join(ROOT, slug, "src/main/res/drawable/bg.png")
        if os.path.exists(_asset):
            return open(_asset, "rb").read()
    spec = SPEC[slug]; dial = spec.get("dial", "plain")
    img = Image.new("RGBA", (450, 450), (0, 0, 0, 255))
    d = ImageDraw.Draw(img); d._image = img
    W = (255,255,255,255)
    if dial == "analog":
        pass  # stock default tick style None: no ticks, no numerals
    elif dial == "pilot":
        _ticks(d, (204,228,223,255), r_out=223, major=17, minor=10, wmaj=3, wmin=2)  # ticks measure flush to r223 with 17/10 lengths on the stock preview (was r218, 13/7)
        for _lab, _cx, _cy, _up in [("12",225,79,True),("11",149,93,False),("1",301,93,False),("10",100,150,False),("2",357,150,False),("9",79,225,True),("8",93,301,False),("4",357,301,False),("7",149,357,False),("5",301,357,False),("6",225,371,True)]:
            if _up:
                _glyph_text(d, (_cx, _cy), _lab, 74 if _lab == "12" else 78, (204,228,223,255), weight=850, stroke=0, stretch=1.18 if _lab in ("9", "6") else 1.0)  # upright 9/6 ink measures 47px wide vs 40 for the instance at size72; 12 pair 62 vs 69
            else:
                from PIL import Image as _PI, ImageDraw as _PD
                _tile = _PI.new("RGBA", (150, 96), (0,0,0,0)); _td = _PD.Draw(_tile)
                _center_text(_td, (75,48), _lab, _font(44, weight=800), (204,228,223,255), stroke=0)
                _ang = math.degrees(math.atan2(_cy-225, _cx-225)) + 90
                if 90 < _ang < 270: _ang -= 180
                _tile = _tile.rotate(-_ang, resample=_PI.BICUBIC, expand=False)
                d._image.paste(_tile, (int(_cx-75), int(_cy-48)), _tile)
        for h in (0,3,6,9):
            a = math.radians(h * 30 - 90); x, y = 225 + 213 * math.cos(a), 225 + 213 * math.sin(a)
            d.ellipse([x-8,y-8,x+8,y+8], fill=(204,228,223,255))
        d.rounded_rectangle([342,205,403,246], radius=12, outline=(220,238,232,255), width=4)
    elif dial == "pilotbold":
        # Stock (jrk/jrl, 192 grid x2.34375): hour-digits radii
        # (60,56) -> (141,131), textSize 49 -> 115, typeface
        # google_sans_flex wght500/wdth100/ROND100 (jrp case0).
        for _m in range(60):
            _a = math.radians(_m * 6 - 90); _maj = _m % 5 == 0
            _ln = 23 if _maj else 10
            d.line([225 + (223-_ln) * math.cos(_a), 225 + (223-_ln) * math.sin(_a), 225 + 223 * math.cos(_a), 225 + 223 * math.sin(_a)], fill=(204,228,223,255), width=5 if _maj else 2)
        # Jan radii (60,56) -> (141,131) rechecked against the one
        # hand-free numeral on the stock preview: "6" ink is 70x76 at
        # centre (225,354) (450 scale), which the (141,131) placement
        # already matches; the shipped wght500/ROND100 instance is
        # exact, so the shortfall is width only - size 118 with
        # horizontal stretch 1.22 (stock text boxes scale glyphs
        # non-uniformly to their box).
        _ELEM_FONT[0] = (500, 100, 100, 18)
        _numerals(d, [("12",0),("9",9),("6",6)], 141, 112, (204,228,223,255), weight=500, ry=131, stretch=1.12)
        _ELEM_FONT[0] = None
        d.rounded_rectangle([342,205,403,246], radius=12, outline=W, width=4)
    elif dial == "analogbold":
        # Stock (ixn/ixm, 192 grid x2.34375): hour-digits radii
        # (57,48) -> (134,113), textSize 70 -> 164, typeface options
        # (iwy case20) Standard wght676/wdth80 vs Rounded
        # wght1000/wdth80/ROND100; the stock preview is Rounded.
        # Only 12/9/6 (3 is the date window, ixm.b).
        _numerals(d, [("12",0),("9",9),("6",6)], 134, 164, (162,121,165,255), weight=1000, stroke=0, ry=113, stretch=1.0)
        d.rounded_rectangle([328,200,409,253], radius=12, outline=(250,187,255,255), width=4)
    elif dial == "pacific":
        _ticks(d, (190,205,225,255), major=16, minor=8)
        for h in range(12):
            a = math.radians(h * 30 - 90); x, y = 225 + 160 * math.cos(a), 225 + 160 * math.sin(a)
            # Pacific vectors (rwf.apk res/MG.xml,jx.xml,DF.xml,LY.xml,i6.xml,
            # viewport 193, x450/193): large circle r8.2->38px dia, small
            # r7.1->33px, rect_lr 25x12.8->58x30, rect_tb 12.8x18.7->30x44.
            if h in (0,): d.polygon([(x,y+21),(x-24,y-20),(x+24,y-20)], fill=(162,194,247,255))
            elif h in (3,9): d.rounded_rectangle([x-29,y-15,x+29,y+15], radius=13, fill=(162,194,247,255))
            elif h in (6,): d.rounded_rectangle([x-15,y-22,x+15,y+22], radius=13, fill=(162,194,247,255))
            else: d.ellipse([x-18,y-18,x+18,y+18], fill=(48,58,74,255))  # small circle, orig preview dia ~36px at 450
    elif dial == "field":
        for m in range(12):
            if m in (0, 3, 6, 9): continue
            a = math.radians(m * 30 - 90)
            d.line([225 + 188 * math.cos(a), 225 + 188 * math.sin(a), 225 + 213 * math.cos(a), 225 + 213 * math.sin(a)], fill=(209,171,227,255), width=10)
        _numerals(d, [("3",3),("6",6),("9",9)], 197, 78, (209,171,227,255), weight=500, stroke=0, ry=188)
        d.polygon([(206,13),(244,13),(225,42)], fill=(255,121,250,255))
    elif dial == "rotation":
        # Indices Lottie (res/Bg.json): 12 rounded ticks, r169-224,
        # width 10, slate #2B364C.
        for _h in range(12):
            _a = math.radians(_h * 30 - 90)
            _x1, _y1 = 225 + 174 * math.cos(_a), 225 + 174 * math.sin(_a)
            _x2, _y2 = 225 + 221 * math.cos(_a), 225 + 221 * math.sin(_a)
            d.line([_x1, _y1, _x2, _y2], fill=(43,54,76,255), width=10)
            d.ellipse([_x1-5,_y1-5,_x1+5,_y1+5], fill=(43,54,76,255)); d.ellipse([_x2-5,_y2-5,_x2+5,_y2+5], fill=(43,54,76,255))
        # Slot disc lives in the slot layout (bulb=), not bg.png.
    elif dial == "shapes":
        # Exact Lottie res/pt.json (lottiedata_googleshapes, 576x576
        # @60fps, group scale x3, ALL scale .977, x450/576): markers at
        # clock positions 1-12, centre (225,225) r202.5. Sizes = path
        # extent x3 x layer-scale x.977 x450/576; fills from fl/st.
        # Lottie pt.json shape paths per clock position (path type in
        # parens): 12 circle, 1 capsule stroke, 2 circle, 3 rounded
        # square, 4 triangle, 5 pentagon rot30, 6 G, 7 capsule, 8
        # circle, 9 square rot-45, 10 triangle rot-90, 11 pentagon.
        for (x, y, shp, c, s) in [(225,23,"circ",(196,196,196,255),25),(324,53,"slash",(30,142,62,255),27),(403,122,"circ",(253,215,99,255),22),(428,225,"sq",(197,34,31,255),22),(395,327,"tri",(130,169,232,255),26),(324,401,"pent30",(147,66,230,255),25),(126,397,"slash",(129,201,149,255),27),(47,328,"circ",(242,153,0,255),18),(24,225,"dia",(242,139,130,255),26),(50,121,"trir",(26,115,232,255),26),(123,50,"pent",(197,138,249,255),25)]:
            _h = s / 2
            if shp=="circ": d.ellipse([x-_h,y-_h,x+_h,y+_h], fill=c)
            elif shp=="dia": d.polygon([(x,y-_h),(x+_h,y),(x,y+_h),(x-_h,y)], fill=c)
            elif shp=="sq": d.rounded_rectangle([x-_h,y-_h,x+_h,y+_h], radius=4, fill=c)
            elif shp=="tri": d.polygon([(x,y-_h),(x+_h,y+_h*0.8),(x-_h,y+_h*0.8)], fill=c)
            elif shp=="trir": d.polygon([(x+_h,y),(x-_h,y+_h),(x-_h,y-_h)], fill=c)
            elif shp=="slash":
                d.line([x-6,y+11,x+6,y-11], fill=c, width=13)
                d.ellipse([x-12.5,y+4.5,x+0.5,y+17.5], fill=c); d.ellipse([x-0.5,y-17.5,x+12.5,y-4.5], fill=c)
            else:
                _rot = 30 if shp == "pent30" else 0
                d.polygon([(x + _h * math.cos(math.radians(-90 + _rot + i * 72)), y + _h * math.sin(math.radians(-90 + _rot + i * 72))) for i in range(5)], fill=c)
        # Lottie layers 14/15: "G" at 6 o'clock — white ring (ellipse
        # 44.6 at scale .598 -> d24, stroke 11*.598 -> 6) plus its bar.
        d.ellipse([213,408,237,432], outline=(255,255,255,255), width=5)
        d.rectangle([225,417,238,423], fill=(255,255,255,255))
    elif dial == "ink":
        # TidalPool anim_page_0..9 (res/zl1,O21,Ql,yj,-U,8D,3v,VZ,SQ,
        # ht.png) are 512x512 nodpi full-face frames: pool bounds are
        # the full dial, x450/512. Own procedural pool fills it.
        # TidalPool frames are 512x512 full-face (res anim_page_*): pool
        # bounds are exactly the full dial [0,0,450,450]; outside is black.
        # Stock preview frame: near-black pool, bright swirl only in the
        # SE quadrant and a bright curl along the bottom rim.
        # No disc: the stock frame is pure black outside the pool
        # swirl, which occupies the SE quadrant (bright bottom curl,
        # grey mid swirls, dark voids between them).
        from PIL import Image as _II, ImageFilter as _IF
        import random as _irnd
        _ir = _irnd.Random(23)
        _sheen = _II.new("RGBA", (450,450), (0,0,0,0)); _sd = ImageDraw.Draw(_sheen)
        for _i in range(46):  # swirl wisps concentrated SE (stock frame)
            _a = _ir.uniform(-0.5, 1.6); _rr = _ir.uniform(55, 180)
            _cx, _cy = 225 + _rr*math.cos(_a)*0.92, 225 + _rr*math.sin(_a)*0.8
            _w, _h = _ir.uniform(30,100), _ir.uniform(10,30)
            _sd.ellipse([_cx-_w,_cy-_h,_cx+_w,_cy+_h], fill=(190,190,205,_ir.randint(6,18)))
        # Bright curl: a soft arc band along the bottom rim (r~200,
        # SE quadrant), the one bright element in the stock frame.
        _sd.arc([28,28,422,422], 42, 108, fill=(232,232,242,60), width=10)
        _sd.arc([45,45,405,405], 48, 102, fill=(215,215,228,40), width=8)
        for _i in range(10):  # bright rim curl along the lower edge
            _a = math.radians(_ir.uniform(18,100)); _rr = _ir.uniform(150,198)
            _cx, _cy = 225 + _rr*math.cos(_a), 225 + _rr*math.sin(_a)
            _sd.ellipse([_cx-32,_cy-11,_cx+32,_cy+11], fill=(228,228,240,_ir.randint(12,30)))
        _sheen = _sheen.filter(_IF.GaussianBlur(6))
        img.paste(_sheen, (0,0), _sheen)
        _curl = _II.new("RGBA", (450,450), (0,0,0,0)); _cd = ImageDraw.Draw(_curl)
        for _cx,_cy,_w,_h,_al in [(150,368,45,16,110),(170,385,62,20,105),(225,400,68,22,120),(275,390,58,20,100),(330,375,50,18,80)]:
            _cd.ellipse([_cx-_w,_cy-_h,_cx+_w,_cy+_h], fill=(215,215,228,_al))
        _curl = _curl.filter(_IF.GaussianBlur(7))
        img.paste(_curl, (0,0), _curl)
        _void = _II.new("RGBA", (450,450), (0,0,0,0)); _vd = ImageDraw.Draw(_void)
        for _i in range(16):  # dark swirl voids inside the pool
            _a = _ir.uniform(-0.3, 1.5); _rr = _ir.uniform(60, 155)
            _cx, _cy = 225 + _rr*math.cos(_a)*0.92, 225 + _rr*math.sin(_a)*0.8
            _w, _h = _ir.uniform(22,70), _ir.uniform(8,22)
            _vd.ellipse([_cx-_w,_cy-_h,_cx+_w,_cy+_h], fill=(0,0,0,_ir.randint(60,120)))
        _void = _void.filter(_IF.GaussianBlur(9))
        img.paste(_void, (0,0), _void); d = ImageDraw.Draw(img); d._image = img
        _numerals(d, [("12",0),("3",3),("6",6),("9",9)], 196, 36, (200,204,210,255), weight=550, stroke=0)
    elif dial == "timeintime":
        pass  # main disc + hands are live PartDraw/AnalogClock elements; bg stays black
    elif dial == "arcs":
        # Perimeter arc tracks live in arcs_outer_slots() layouts,
        # not bg (slot-owned bulb/arc visuals); dial rings stay.
        d.ellipse([13,13,437,437], outline=(105,140,148,255), width=2)
        d.ellipse([37,37,413,413], outline=(80,120,128,255), width=2)
        _ticks(d, (105,140,148,255), r_out=212, major=26, minor=12, wmaj=3, wmin=2)
    elif dial == "chrono":
        d.ellipse([0,0,450,450], fill=(150,160,153,255))
        d.ellipse([40,40,410,410], fill=(214,225,212,255))
        # Tachymeter bezel (chronograph/symbols/bezels.defs TachymeterBezel
        # + main.css .bezel-container): label centred at 22.5deg, each value
        # as tangential textArc at r238 @480 -> r211 @450, font22 -> 21;
        # lime dot r4 at cy-210 @480 -> r195 @450 in every value section.
        _bezel = [(60,0),(500,43),(400,54),(300,72),(240,90),(200,108),(180,120),(160,135),(150,144),(140,156),(130,166),(120,180),(110,196),(100,216),(90,240),(85,255),(80,270),(75,288),(70,309),(65,332)]
        _arc_text(d, "TACHYMETER", 211, 22.5, 20, (72,82,66,255), spacing=0.55)
        for val, deg in _bezel:
            _arc_text(d, str(val), 211, deg, 19, (72,82,66,255), flip=90 < deg < 270, spacing=0.62)
            _ha = math.radians(deg - 90); _hx, _hy = 225 + 195 * math.cos(_ha), 225 + 195 * math.sin(_ha)
            d.ellipse([_hx-3.5,_hy-3.5,_hx+3.5,_hy+3.5], fill=(205,242,45,255))
        # Time ticks (dials.defs): major image 4x20, minor 4x12 at
        # fill-opacity .5, in the 400px dial @480 -> r169-188 @450.
        _ticks(d, (90,96,92,255), r_out=188, major=18, minor=11, wmaj=4, wmin=4, only_major=True)
        for _tm in range(60):
            if _tm % 5 == 0: continue
            _ta = math.radians(_tm * 6 - 90)
            d.line([225 + 177 * math.cos(_ta), 225 + 177 * math.sin(_ta), 225 + 188 * math.cos(_ta), 225 + 188 * math.sin(_ta)], fill=(152,160,152,255), width=4)
        # Stock hour markers omit 3/6/9 (subdials sit there); textArc
        # font28 @480 -> 26 @450.
        _numerals(d, [(str(h), h % 12) for h in range(1,13) if h % 12 not in (3, 6, 9)], 144, 26, (72,82,66,255))
        # Subdials are 120px at centre +/-108 (Koru) -> centres below.
        # Tick/numeral geometry measured from stock images/subdial_*.png
        # (120px): numbers at r32, 12 major ticks r43-55, 24 minor ticks
        # at +9/+19deg in each 30deg sector at r50-57 (all x0.9375).
        for (cx, cy, labs, angs) in [(124,225,["12","3","6","9"],[0,90,180,270]),(326,225,["30","10","20"],[0,90,270]),(225,326,["60","15","30","45"],[0,90,180,270])]:
            d.ellipse([cx-56,cy-56,cx+56,cy+56], fill=(41,50,42,255))
            for lab, ang in zip(labs, angs):
                a = math.radians(ang - 90); _center_text(d, (cx + 28*math.cos(a), cy + 28*math.sin(a)), lab, _font(23), (160,170,160,255))
            for _tm in range(12):
                _ta = math.radians(_tm * 30 - 90)
                d.line([cx + 40 * math.cos(_ta), cy + 40 * math.sin(_ta), cx + 51 * math.cos(_ta), cy + 51 * math.sin(_ta)], fill=(160,170,160,255), width=4)
            for _sec in range(12):
                for _off in (9, 19):
                    _ta = math.radians(_sec * 30 + _off - 90)
                    d.line([cx + 49 * math.cos(_ta), cy + 49 * math.sin(_ta), cx + 53 * math.cos(_ta), cy + 53 * math.sin(_ta)], fill=(125,135,125,255), width=3)
            # Needles are live PartImages now; bg keeps only the pin.
            d.ellipse([cx-5,cy-5,cx+5,cy+5], fill=(200,230,80,255))
    elif dial == "vista":
        # Stock silhouettes scaled from the 480 original (hill
        # 48,133-398,201; lake 27,210-441,339; fore 87,365-360,449;
        # sun centre 376,129 d37): smooth blobs, palm silhouettes.
        # Flat-topped hill (stock Ocean scene): low plateau, not a
        # peak; long right taper. Bounds above (480 -> 450).
        def _smooth(pts, closed=True):
            # Catmull-Rom through the control points: stock shapes are
            # smooth organic blobs, not straight-edged polygons.
            _p = pts
            if closed: _p = [_p[-1]] + _p + [_p[0], _p[1]]
            else: _p = [_p[0]] + _p + [_p[-1]]
            _out = []
            for _i in range(len(_p) - 3):
                _p0, _p1, _p2, _p3 = _p[_i], _p[_i+1], _p[_i+2], _p[_i+3]
                for _t in range(8):
                    _u = _t / 8
                    _out.append(tuple(0.5*((2*_p1[k]) + (-_p0[k]+_p2[k])*_u + (2*_p0[k]-5*_p1[k]+4*_p2[k]-_p3[k])*_u*_u + (-_p0[k]+3*_p1[k]-3*_p2[k]+_p3[k])*_u*_u*_u) for k in (0,1)))
            return _out
        # Measured on the 480 stock scene (x0.9375): hill top y133 at
        # the left peak, long gentle descent to y201 at x398, base
        # y188-201; lake top y210, bottom shallow left (y238-287),
        # deep at x240-288 (y327-339); fore top y365 sloping to
        # y409, bottom to y449.
        # Blob contours traced from the shipped dial (450 scale,
        # column extremes of each colour region, palm-occluded lake
        # columns interpolated along the south shore).
        _hill = _smooth([(39, 223), (45, 169), (48, 163), (51, 157), (54, 154), (57, 150), (60, 147), (63, 143), (66, 139), (69, 136), (72, 134), (75, 131), (78, 129), (81, 128), (84, 127), (87, 126), (90, 125), (93, 125), (96, 125), (99, 125), (102, 125), (105, 125), (108, 125), (111, 125), (114, 125), (117, 125), (120, 125), (123, 125), (126, 125), (129, 125), (132, 125), (135, 126), (138, 126), (141, 126), (144, 126), (147, 127), (150, 127), (153, 127), (156, 128), (159, 130), (162, 129), (165, 130), (168, 131), (171, 132), (174, 133), (177, 134), (180, 137), (183, 137), (186, 137), (189, 138), (192, 139), (195, 140), (198, 141), (201, 142), (204, 143), (207, 144), (210, 145), (213, 146), (216, 147), (219, 148), (222, 150), (225, 151), (228, 152), (231, 153), (234, 154), (237, 155), (240, 156), (243, 157), (246, 157), (249, 158), (252, 158), (255, 158), (258, 159), (261, 159), (264, 160), (267, 160), (270, 161), (273, 161), (276, 162), (279, 162), (282, 163), (285, 163), (288, 164), (291, 164), (294, 164), (297, 165), (300, 166), (303, 166), (306, 167), (309, 168), (312, 168), (315, 169), (318, 169), (321, 170), (324, 171), (327, 171), (330, 172), (333, 173), (336, 173), (339, 174), (342, 174), (345, 175), (348, 176), (351, 176), (354, 177), (357, 178), (360, 179), (363, 181), (366, 182), (369, 184), (372, 185), (375, 197), (378, 197), (381, 197), (381, 197), (378, 197), (375, 197), (372, 188), (369, 188), (366, 188), (363, 188), (360, 188), (357, 188), (354, 188), (351, 188), (348, 188), (345, 188), (342, 187), (339, 187), (336, 187), (333, 187), (330, 187), (327, 187), (324, 187), (321, 187), (318, 187), (315, 187), (312, 187), (309, 187), (306, 186), (303, 186), (300, 186), (297, 186), (294, 186), (291, 186), (288, 186), (285, 186), (282, 186), (279, 186), (276, 186), (273, 186), (270, 185), (267, 185), (264, 185), (261, 185), (258, 185), (255, 185), (252, 185), (249, 185), (246, 185), (243, 184), (240, 184), (237, 184), (234, 184), (231, 184), (228, 184), (225, 184), (222, 183), (219, 183), (216, 183), (213, 182), (210, 182), (207, 182), (204, 182), (201, 181), (198, 181), (195, 181), (192, 180), (189, 180), (186, 180), (183, 180), (180, 179), (177, 179), (174, 179), (171, 178), (168, 178), (165, 178), (162, 178), (159, 177), (156, 177), (153, 177), (150, 177), (147, 177), (144, 177), (141, 177), (138, 177), (135, 177), (132, 177), (129, 177), (126, 177), (123, 177), (120, 177), (117, 177), (114, 177), (111, 177), (108, 177), (105, 177), (102, 177), (99, 177), (96, 177), (93, 176), (90, 176), (87, 176), (84, 176), (81, 176), (78, 176), (75, 176), (72, 176), (69, 176), (66, 176), (63, 176), (60, 176), (57, 176), (54, 176), (51, 176), (48, 174), (45, 171), (39, 223)])
        d.polygon(_hill, fill=(120,163,127,255))
        # Lake polygon traced from the shipped dial, palm notches
        # included (the palm leaves are drawn over it next).
        _lake = [(27, 201), (30, 198), (33, 197), (36, 197), (39, 197), (42, 197), (45, 197), (48, 197), (51, 198), (54, 198), (57, 198), (60, 198), (63, 198), (66, 198), (69, 198), (72, 198), (75, 198), (78, 198), (81, 198), (84, 198), (87, 198), (90, 198), (93, 198), (96, 198), (99, 198), (102, 198), (105, 198), (108, 198), (111, 197), (114, 197), (117, 197), (120, 197), (123, 197), (126, 197), (129, 197), (132, 197), (135, 197), (138, 197), (141, 197), (144, 197), (147, 197), (150, 197), (153, 197), (156, 197), (159, 197), (162, 197), (165, 197), (168, 197), (171, 197), (174, 197), (177, 197), (180, 197), (183, 197), (186, 197), (189, 197), (192, 197), (195, 197), (198, 197), (201, 197), (204, 197), (207, 197), (210, 197), (213, 197), (216, 197), (219, 197), (222, 197), (225, 197), (228, 197), (231, 197), (234, 197), (237, 197), (240, 197), (243, 197), (246, 197), (249, 197), (252, 197), (255, 197), (258, 197), (261, 197), (264, 197), (267, 197), (270, 197), (273, 197), (276, 197), (279, 197), (282, 197), (285, 197), (288, 197), (291, 197), (294, 197), (297, 197), (300, 197), (303, 243), (306, 197), (309, 197), (312, 197), (315, 197), (318, 197), (321, 197), (324, 197), (327, 197), (330, 197), (333, 197), (336, 197), (339, 197), (342, 197), (345, 197), (348, 197), (351, 197), (354, 197), (357, 197), (366, 269), (369, 198), (372, 198), (375, 198), (378, 198), (381, 198), (384, 198), (387, 198), (390, 198), (393, 199), (396, 200), (399, 293), (402, 280), (405, 276), (408, 268), (411, 254), (411, 259), (408, 283), (405, 298), (402, 304), (399, 306), (396, 205), (393, 208), (390, 214), (387, 220), (384, 228), (381, 240), (378, 252), (375, 258), (372, 265), (369, 273), (366, 292), (357, 197), (354, 205), (351, 212), (348, 218), (345, 225), (342, 254), (339, 271), (336, 271), (333, 258), (330, 250), (327, 243), (324, 235), (321, 228), (318, 220), (315, 215), (312, 210), (309, 210), (306, 219), (303, 289), (300, 287), (297, 284), (294, 282), (291, 279), (288, 274), (285, 271), (282, 269), (279, 267), (276, 265), (273, 263), (270, 261), (267, 262), (264, 318), (261, 318), (258, 318), (255, 318), (252, 317), (249, 317), (246, 316), (243, 315), (240, 314), (237, 314), (234, 313), (231, 310), (228, 308), (225, 305), (222, 303), (219, 298), (216, 292), (213, 287), (210, 282), (207, 279), (204, 276), (201, 275), (198, 273), (195, 272), (192, 271), (189, 269), (186, 269), (183, 269), (180, 269), (177, 269), (174, 269), (171, 269), (168, 269), (165, 269), (162, 269), (159, 268), (156, 268), (153, 268), (150, 268), (147, 268), (144, 268), (141, 268), (138, 268), (135, 268), (132, 268), (129, 268), (126, 268), (123, 268), (120, 268), (117, 268), (114, 268), (111, 268), (108, 268), (105, 268), (102, 267), (99, 267), (96, 266), (93, 266), (90, 265), (87, 265), (84, 261), (81, 258), (78, 239), (75, 233), (72, 230), (69, 227), (66, 226), (63, 225), (60, 224), (57, 223), (54, 222), (51, 222), (48, 222), (45, 222), (42, 222), (39, 222), (36, 222), (33, 222), (30, 222), (27, 218)]
        d.polygon(_lake, fill=(134,182,239,255))
        _fore = _smooth([(84, 348), (87, 346), (90, 343), (93, 342), (96, 344), (99, 344), (102, 344), (105, 344), (108, 344), (111, 345), (114, 345), (117, 346), (120, 347), (123, 347), (126, 347), (129, 348), (132, 348), (135, 348), (138, 350), (141, 350), (144, 350), (147, 351), (150, 351), (153, 351), (156, 351), (159, 351), (162, 352), (165, 352), (168, 352), (171, 352), (174, 352), (177, 353), (180, 353), (183, 354), (186, 355), (189, 355), (192, 356), (195, 356), (198, 358), (201, 359), (204, 361), (207, 363), (210, 364), (213, 366), (216, 368), (219, 369), (222, 371), (225, 373), (228, 375), (231, 376), (234, 377), (237, 379), (240, 379), (243, 380), (246, 381), (249, 381), (252, 382), (255, 382), (258, 382), (261, 382), (264, 383), (267, 383), (270, 384), (273, 384), (276, 384), (279, 384), (282, 384), (285, 384), (288, 384), (291, 383), (294, 383), (297, 383), (300, 383), (303, 383), (306, 384), (309, 383), (312, 383), (315, 382), (318, 382), (321, 382), (324, 382), (327, 382), (330, 382), (333, 382), (336, 385), (336, 391), (333, 392), (330, 394), (327, 395), (324, 397), (321, 398), (318, 400), (315, 401), (312, 403), (309, 404), (306, 406), (303, 407), (300, 408), (297, 409), (294, 410), (291, 410), (288, 411), (285, 411), (282, 412), (279, 413), (276, 413), (273, 414), (270, 415), (267, 416), (264, 417), (261, 417), (258, 417), (255, 418), (252, 418), (249, 418), (246, 420), (243, 420), (240, 420), (237, 420), (234, 420), (231, 420), (228, 420), (225, 420), (222, 420), (219, 420), (216, 420), (213, 420), (210, 420), (207, 420), (204, 419), (201, 418), (198, 418), (195, 417), (192, 417), (189, 416), (186, 415), (183, 414), (180, 413), (177, 412), (174, 411), (171, 410), (168, 409), (165, 409), (162, 408), (159, 407), (156, 406), (153, 404), (150, 403), (147, 402), (144, 401), (141, 400), (138, 399), (135, 397), (132, 396), (129, 395), (126, 393), (123, 391), (120, 390), (117, 388), (114, 386), (111, 383), (108, 382), (105, 380), (102, 377), (99, 373), (96, 370), (93, 366), (90, 364), (87, 360), (84, 355)])
        d.polygon(_fore, fill=(194,211,140,255))
        # Sun is scene art inside the stock Ocean scene (top-right,
        # centre ~376,129 d37 on 480 -> 353,121 d35 on 450): static
        # bg art, not a live hour-driven element.
        d.ellipse([337,105,369,137], fill=(246,247,205,255))
        # Palm silhouettes: black fronds only (no trunks), rooted at
        # the lake's lower-right shore and fanning up over the water.
        # Stock palms: separated thin pointed leaves (w~16@480 -> 15@450,
        # tips to y~215@480 -> 202) rooted at the lake's SE shore.
        # Broad tapered leaves (stock black area spans x262-413,
        # tips up to the lake top edge), not thin grass spikes.
        pass  # palm silhouette is the lake polygon's traced south-shore notches (black on black below them)
    elif dial == "arts":
        # Artwork window exact (artsandculture/main.css:251, 456 grid):
        # #art-container 220x312 at x50% y80 top-middle -> (117,79,
        # 216x308) on 450. Own procedural painting (cypress + swirled
        # sky); no stock artwork ships. Colours/shapes measured by
        # region from the stock preview (450-scale window rows):
        # sky teal (108,163,150) w/ cream swirls, cloud cream
        # (225,214,195), hills (104,124,118), field (104,122,68)
        # w/ yellow-green strokes, cypress (54,70,34)-(105,110,65).
        d.rectangle([117,79,333,387], fill=(128,168,140,255))
        import random as _rnd
        _r = _rnd.Random(11)
        for _i in range(46):  # sky swirl strokes (teal/cream, low contrast)
            _x, _y = _r.randint(126,326), _r.randint(88,240)
            _col = _r.choice([(168,205,190,255),(182,210,175,255),(225,220,190,255),(150,190,170,255)])
            d.arc([_x-34,_y-14,_x+34,_y+14], _r.randint(0,200), _r.randint(210,350), fill=_col, width=3)
        d.arc([282,100,312,130], 300, 140, fill=(240,225,150,255), width=4)  # crescent
        for _i in range(16):  # cream cloud mass, right of cypress (overlapping ellipses)
            _x, _y = 282+_r.randint(-28,38), 205+_r.randint(-36,48)
            _col = _r.choice([(198,200,170,255),(202,194,152,255),(190,184,160,255),(208,202,178,255)])
            d.ellipse([_x-38,_y-16,_x+38,_y+16], fill=_col)
        d.polygon([(225,268),(285,248),(333,262),(333,332),(225,332)], fill=(104,124,118,255))  # blue hills
        d.rectangle([117,330,333,387], fill=(112,118,66,255))  # field base (yellow-green)
        for _i in range(240):  # field brush strokes + flower dots
            _x, _y = _r.randint(120,330), _r.randint(332,384)
            _col = _r.choice([(140,142,82,255),(190,185,72,255),(160,158,88,255),(118,130,72,255),(220,215,125,255)])
            d.line([_x,_y,_x+_r.randint(-14,14),_y+_r.randint(-4,4)], fill=_col, width=3)
        import math as _m
        for (cx0, top, base, halfw, col) in [(188,88,368,58,(54,70,34,255)), (142,150,368,34,(60,78,40,255))]:
            pts = []
            for i in range(15):
                t_ = i / 14; yv = top + (base-top)*t_; wv = 6 + halfw*_m.sin(t_*_m.pi)**0.65
                pts.append((cx0 - wv + 7*_m.sin(t_*9), yv))
            for i in range(14, -1, -1):
                t_ = i / 14; yv = top + (base-top)*t_; wv = 6 + halfw*0.72*_m.sin(t_*_m.pi)**0.65
                pts.append((cx0 + wv + 7*_m.cos(t_*7), yv))
            d.polygon(pts, fill=col)
            for _i in range(900):  # cypress impasto: varied greens incl yellow highlights
                _x, _y = cx0+_r.randint(-52,52), _r.randint(top+8, base-6)
                _hw = 6 + halfw*_m.sin(max(0.0, min(1.0, (_y-top)/max(base-top,1)))*_m.pi)**0.65
                if abs(_x-cx0) > _hw: continue
                _col2 = _r.choice([(60,72,36,255),(72,80,44,255),(83,84,49,255),(52,66,32,255),(94,96,58,255),(44,58,28,255),(105,110,65,255)])
                d.line([_x,_y,_x+_r.randint(-6,6),_y+_r.randint(3,9)], fill=_col2, width=2)
        _center_text(d, (225,418), "&", _font(28), (110,122,84,255))
        # Painterly softness: blur the window only (measured: blur
        # radius 3 on the window cuts preview bigdiff ~1.8pts vs
        # sharp strokes, matching the stock impasto softness).
        from PIL import ImageFilter as _IF
        _win = img.crop((117,79,333,387)).filter(_IF.GaussianBlur(1))
        img.paste(_win, (117,79)); d = ImageDraw.Draw(img); d._image = img
        # Sky swirls may overshoot the window; the stock artwork is
        # contained, so repaint the black surround.
        d.rectangle([0,79,117,387], fill=(0,0,0,255)); d.rectangle([333,79,450,387], fill=(0,0,0,255))
        d.rectangle([117,0,333,79], fill=(0,0,0,255)); d.rectangle([117,387,333,450], fill=(0,0,0,255))
    elif dial == "weave":
        # Exact pill pattern from stock Tubes pills.defs (317 pills,
        # translate/rotate/rect translated 480->450; pill brightness
        # from the defs opacity, green from the Olive colorway).
        _PILLS = [(10, 227, -11, 16, 5, 0.38), (13, 254, -17, 15, 5, 0.39), (13, 198, 0, 17, 6, 0.4), (16, 220, -2, 18, 6, 0.49), (18, 283, -24, 14, 5, 0.38), (18, 248, -12, 17, 6, 0.5), (20, 170, 4, 19, 6, 0.42), (21, 191, 2, 19, 6, 0.52), (22, 277, -22, 15, 5, 0.48), (23, 149, 5, 15, 5, 0.37), (26, 215, -1, 20, 6, 0.68), (27, 244, -5, 19, 6, 0.7), (28, 165, 10, 19, 7, 0.54), (28, 308, -29, 15, 5, 0.39), (31, 273, -16, 17, 6, 0.67), (31, 142, 8, 19, 6, 0.44), (32, 187, 8, 21, 7, 0.73), (33, 303, -28, 16, 6, 0.51), (38, 243, -2, 20, 7, 0.84), (38, 214, 5, 22, 7, 0.85), (40, 161, 16, 21, 8, 0.75), (41, 301, -23, 17, 6, 0.69), (41, 120, 7, 18, 6, 0.42), (42, 272, -11, 19, 6, 0.82), (42, 332, -38, 14, 5, 0.41), (43, 138, 13, 21, 7, 0.63), (45, 186, 15, 22, 7, 0.87), (48, 330, -34, 15, 5, 0.55), (52, 100, 6, 18, 6, 0.39), (53, 215, 9, 22, 7, 0.93), (53, 302, -21, 18, 6, 0.83), (53, 245, 1, 21, 7, 0.93), (53, 115, 11, 20, 7, 0.58), (55, 161, 21, 22, 8, 0.88), (57, 274, -7, 20, 7, 0.92), (58, 136, 21, 22, 7, 0.82), (59, 330, -32, 15, 6, 0.73), (59, 356, -46, 13, 5, 0.41), (62, 189, 20, 22, 8, 0.95), (66, 96, 10, 19, 7, 0.54), (68, 355, -44, 14, 5, 0.56), (69, 306, -15, 19, 7, 0.92), (69, 114, 19, 22, 8, 0.8), (70, 81, 3, 19, 6, 0.41), (72, 250, 7, 21, 7, 0.98), (72, 221, 15, 22, 8, 0.98), (73, 332, -28, 17, 6, 0.85), (74, 164, 28, 24, 8, 0.96), (74, 380, -59, 11, 4, 0.34), (75, 280, -4, 21, 7, 0.96), (76, 138, 27, 22, 8, 0.93), (80, 358, -40, 15, 5, 0.71), (81, 379, -56, 12, 4, 0.42), (82, 94, 16, 20, 7, 0.76), (82, 195, 24, 23, 8, 0.99), (86, 77, 4, 21, 7, 0.58), (88, 116, 24, 22, 8, 0.92), (89, 312, -13, 20, 7, 0.96), (90, 380, -53, 13, 4, 0.51), (92, 339, -24, 18, 6, 0.91), (92, 63, -4, 17, 6, 0.43), (94, 230, 20, 23, 8, 1.0), (95, 260, 10, 22, 8, 1.0), (96, 171, 32, 24, 8, 0.99), (97, 363, -36, 16, 6, 0.82), (97, 143, 33, 24, 8, 0.98), (97, 398, -70, 10, 4, 0.35), (98, 289, 1, 21, 7, 0.99), (102, 96, 20, 22, 8, 0.89), (104, 384, -48, 14, 5, 0.64), (105, 77, 8, 21, 7, 0.79), (105, 50, -12, 16, 5, 0.38), (106, 205, 30, 24, 8, 1.0), (110, 61, -1, 19, 7, 0.62), (110, 122, 29, 23, 8, 0.98), (112, 322, -10, 21, 7, 0.98), (114, 347, -21, 19, 7, 0.95), (116, 405, -64, 12, 4, 0.42), (117, 370, -31, 16, 6, 0.88), (120, 272, 13, 23, 8, 1.0), (120, 242, 24, 24, 8, 1.0), (120, 182, 38, 26, 8, 1.0), (121, 153, 38, 25, 8, 1.0), (123, 301, 3, 22, 8, 1.0), (123, 390, -45, 15, 5, 0.74), (123, 47, -10, 17, 6, 0.51), (125, 102, 22, 22, 8, 0.96), (127, 37, -22, 15, 5, 0.38), (128, 81, 12, 22, 8, 0.91), (131, 62, 1, 20, 7, 0.82), (133, 218, 35, 25, 9, 1.0), (135, 132, 34, 25, 8, 1.0), (136, 421, -70, 10, 3, 0.34), (138, 335, -6, 21, 8, 0.99), (138, 409, -56, 13, 5, 0.54), (139, 359, -18, 19, 7, 0.96), (141, 379, -31, 16, 6, 0.91), (144, 49, -8, 18, 6, 0.74), (146, 36, -19, 17, 6, 0.51), (148, 257, 27, 25, 8, 1.0), (148, 196, 43, 27, 9, 1.0), (149, 287, 16, 23, 8, 1.0), (149, 166, 43, 26, 8, 1.0), (149, 398, -38, 15, 5, 0.81), (150, 315, 4, 22, 8, 1.0), (150, 26, -32, 14, 5, 0.38), (151, 112, 26, 23, 8, 0.99), (153, 88, 16, 22, 8, 0.97), (153, 425, -67, 10, 3, 0.38), (155, 68, 4, 21, 7, 0.92), (160, 417, -52, 13, 5, 0.57), (162, 235, 39, 27, 9, 1.0), (164, 145, 38, 26, 9, 1.0), (166, 370, -16, 19, 7, 0.97), (166, 349, -4, 21, 8, 0.99), (168, 391, -30, 17, 6, 0.91), (169, 53, -5, 19, 7, 0.87), (171, 408, -39, 16, 6, 0.78), (171, 38, -19, 18, 6, 0.73), (172, 27, -30, 15, 5, 0.51), (173, 19, -42, 13, 4, 0.37), (175, 430, -67, 12, 4, 0.39), (178, 274, 30, 25, 8, 1.0), (178, 213, 49, 28, 9, 1.0), (178, 182, 49, 27, 9, 1.0), (179, 303, 17, 23, 8, 1.0), (179, 125, 29, 25, 8, 1.0), (180, 331, 6, 22, 8, 1.0), (180, 99, 18, 23, 8, 1.0), (181, 77, 7, 22, 8, 0.97), (185, 424, -51, 14, 5, 0.55), (188, 13, -53, 11, 4, 0.34), (193, 253, 41, 27, 9, 1.0), (194, 161, 41, 26, 9, 1.0), (195, 384, -16, 19, 7, 0.96), (195, 363, -3, 22, 8, 0.99), (196, 62, -5, 20, 7, 0.95), (197, 402, -28, 18, 6, 0.88), (197, 45, -16, 18, 7, 0.86), (197, 31, -29, 16, 6, 0.7), (198, 416, -39, 16, 6, 0.74), (199, 21, -40, 14, 5, 0.48), (200, 436, -61, 11, 4, 0.37), (209, 231, 53, 28, 9, 1.0), (209, 292, 32, 25, 8, 1.0), (209, 200, 53, 28, 9, 1.0), (210, 320, 19, 24, 8, 1.0), (210, 347, 7, 22, 8, 1.0), (210, 141, 30, 25, 8, 1.0), (210, 113, 19, 23, 8, 1.0), (210, 89, 6, 22, 8, 0.99), (210, 431, -51, 14, 5, 0.47), (212, 14, -51, 12, 4, 0.38), (223, 10, -64, 10, 3, 0.33), (225, 440, -61, 11, 4, 0.34), (225, 425, -38, 15, 5, 0.62), (225, 412, -28, 17, 6, 0.82), (225, 396, -16, 19, 7, 0.93), (225, 377, -2, 21, 7, 0.98), (225, 271, 43, 27, 9, 1.0), (225, 179, 41, 28, 9, 1.0), (225, 74, -6, 20, 7, 0.98), (225, 54, -16, 19, 7, 0.93), (225, 38, -29, 17, 6, 0.82), (225, 26, -40, 15, 5, 0.63), (237, 435, -51, 12, 4, 0.39), (239, 19, -50, 13, 4, 0.47), (240, 361, 7, 22, 8, 0.99), (240, 129, 19, 24, 8, 1.0), (240, 103, 6, 22, 8, 1.0), (240, 337, 19, 24, 8, 1.0), (240, 310, 32, 25, 8, 1.0), (241, 250, 54, 28, 9, 1.0), (241, 219, 53, 28, 9, 1.0), (241, 158, 31, 26, 9, 1.0), (250, 14, -64, 11, 4, 0.37), (251, 429, -40, 15, 5, 0.48), (252, 419, -28, 16, 6, 0.7), (252, 33, -40, 16, 6, 0.74), (253, 405, -16, 19, 7, 0.86), (253, 48, -29, 18, 6, 0.88), (254, 388, -4, 21, 7, 0.95), (254, 66, -15, 19, 7, 0.96), (255, 87, -5, 21, 7, 0.99), (256, 289, 41, 26, 9, 1.0), (257, 197, 41, 28, 9, 1.0), (261, 438, -51, 11, 4, 0.33), (265, 26, -51, 14, 5, 0.55), (269, 373, 6, 22, 8, 0.97), (270, 351, 19, 23, 8, 1.0), (270, 119, 5, 22, 8, 1.0), (271, 325, 31, 24, 8, 1.0), (272, 268, 49, 28, 9, 1.0), (272, 237, 50, 28, 9, 1.0), (272, 176, 29, 25, 8, 1.0), (272, 146, 18, 24, 8, 1.0), (275, 432, -40, 14, 5, 0.36), (276, 20, -64, 12, 4, 0.38), (278, 423, -29, 16, 6, 0.51), (279, 412, -17, 18, 7, 0.73), (279, 42, -42, 16, 5, 0.78), (280, 397, -4, 20, 7, 0.88), (281, 59, -29, 18, 6, 0.91), (283, 79, -18, 19, 7, 0.97), (284, 101, -7, 21, 7, 0.99), (286, 305, 39, 26, 8, 1.0), (288, 215, 39, 26, 9, 1.0), (290, 33, -52, 13, 5, 0.57), (295, 382, 5, 21, 8, 0.92), (296, 25, -68, 11, 4, 0.38), (298, 362, 16, 22, 8, 0.97), (299, 338, 28, 23, 8, 0.99), (300, 425, -29, 15, 5, 0.36), (300, 134, 4, 22, 8, 1.0), (301, 163, 15, 24, 8, 1.0), (301, 284, 43, 26, 9, 1.0), (302, 254, 44, 26, 9, 1.0), (302, 193, 27, 25, 8, 1.0), (303, 414, -19, 17, 6, 0.52), (304, 52, -44, 15, 5, 0.78), (306, 401, -6, 18, 7, 0.74), (308, 70, -31, 17, 6, 0.91), (311, 91, -19, 19, 7, 0.96), (312, 41, -58, 13, 5, 0.54), (312, 115, -9, 20, 7, 0.99), (314, 31, -72, 8, 3, 0.36), (315, 319, 35, 25, 8, 1.0), (317, 232, 35, 26, 9, 1.0), (319, 388, 3, 20, 7, 0.82), (323, 369, 12, 22, 8, 0.91), (323, 413, -21, 15, 5, 0.38), (325, 348, 24, 23, 8, 0.96), (327, 402, -8, 18, 6, 0.53), (327, 148, 2, 22, 8, 1.0), (327, 60, -46, 15, 5, 0.73), (329, 297, 38, 25, 8, 1.0), (330, 268, 39, 26, 9, 1.0), (330, 208, 25, 24, 8, 1.0), (330, 178, 12, 23, 8, 1.0), (330, 46, -60, 12, 4, 0.47), (333, 80, -34, 16, 6, 0.88), (336, 102, -22, 18, 6, 0.95), (338, 128, -11, 20, 7, 0.98), (340, 328, 29, 24, 8, 0.98), (340, 389, 0, 19, 7, 0.62), (344, 245, 31, 24, 8, 1.0), (344, 50, -64, 11, 4, 0.39), (345, 373, 10, 21, 7, 0.79), (346, 400, -13, 17, 5, 0.38), (346, 66, -48, 14, 5, 0.64), (348, 354, 20, 22, 8, 0.9), (352, 160, 0, 21, 7, 0.99), (352, 52, -66, 9, 3, 0.35), (353, 306, 33, 24, 8, 0.98), (353, 87, -36, 15, 6, 0.82), (354, 279, 32, 24, 8, 0.99), (355, 220, 20, 23, 8, 1.0), (355, 190, 9, 23, 8, 1.0), (358, 387, -3, 17, 6, 0.43), (358, 112, -27, 17, 6, 0.91), (360, 70, -51, 13, 5, 0.51), (361, 138, -13, 19, 7, 0.96), (362, 334, 26, 23, 8, 0.91), (364, 373, 5, 19, 7, 0.58), (368, 255, 26, 23, 8, 0.99), (368, 356, 16, 21, 7, 0.75), (370, 92, -41, 15, 5, 0.72), (370, 71, -54, 12, 4, 0.4), (374, 312, 27, 23, 8, 0.93), (375, 170, -4, 20, 7, 0.96), (376, 286, 27, 22, 8, 0.96), (377, 118, -29, 16, 6, 0.85), (378, 229, 15, 22, 8, 0.98), (378, 200, 5, 22, 8, 0.98), (379, 370, 1, 17, 6, 0.41), (381, 144, -16, 18, 7, 0.92), (381, 336, 19, 22, 8, 0.79), (382, 95, -46, 14, 5, 0.56), (384, 354, 11, 20, 7, 0.55), (388, 262, 21, 22, 8, 0.95), (390, 94, -49, 13, 4, 0.42), (391, 120, -31, 16, 6, 0.72), (392, 314, 21, 22, 8, 0.82), (393, 175, -8, 19, 7, 0.92), (395, 289, 22, 22, 8, 0.88), (397, 234, 9, 22, 7, 0.93), (397, 205, 2, 21, 7, 0.93), (397, 148, -19, 17, 6, 0.83), (397, 334, 17, 21, 7, 0.58), (398, 349, 4, 18, 6, 0.4), (402, 120, -36, 15, 5, 0.55), (405, 263, 12, 22, 8, 0.87), (407, 312, 16, 20, 7, 0.63), (407, 118, -39, 14, 5, 0.43), (409, 178, -11, 18, 7, 0.82), (409, 149, -25, 16, 6, 0.69), (409, 330, 11, 19, 7, 0.42), (410, 289, 16, 19, 6, 0.74), (412, 236, 3, 22, 7, 0.84), (412, 207, -4, 21, 7, 0.84), (416, 146, -32, 15, 6, 0.52), (418, 308, 11, 19, 7, 0.45), (419, 262, 7, 20, 7, 0.72), (419, 177, -16, 17, 6, 0.67), (421, 142, -34, 13, 5, 0.41), (422, 286, 11, 19, 6, 0.55), (423, 206, -6, 19, 6, 0.7), (425, 234, 1, 20, 6, 0.68), (427, 173, -19, 15, 5, 0.5), (429, 259, 5, 20, 7, 0.52), (431, 279, 5, 17, 6, 0.4), (431, 167, -23, 14, 5, 0.38), (432, 202, -9, 17, 6, 0.49), (434, 230, -2, 18, 6, 0.48), (437, 252, 1, 17, 6, 0.4), (437, 195, -15, 15, 5, 0.39), (439, 223, -7, 15, 5, 0.4)]
        for (_px, _py, _rot, _pw, _ph, _op) in _PILLS:
            _tile = __import__("PIL.Image", fromlist=["Image"]).new("RGBA", (_pw + 4, _ph + 4), (0,0,0,0))
            _td = ImageDraw.Draw(_tile)
            _g = int(90 + 120 * _op)
            _sw = max(0.0, min(1.0, ((225 - _px) + (_py - 225)) / 450)) * 0.6  # stock pills fade to pale sage toward the bottom-left
            _td.rounded_rectangle([2, 2, _pw + 1, _ph + 1], radius=_ph // 2, fill=(int(_g * (0.48 + 0.52 * _sw)), int(_g * (0.68 + 0.32 * _sw)), int(_g * (0.28 + 0.72 * _sw)), 255))
            _tile = _tile.rotate(-_rot, resample=__import__("PIL.Image", fromlist=["Image"]).BICUBIC, expand=True)
            img.paste(_tile, (int(_px - _tile.width / 2), int(_py - _tile.height / 2)), _tile)
        # Centre scrim: the pill field reads near-black behind the
        # digital clock (stock vertical layout), radial falloff.
        from PIL import Image as _ScrImg
        _scr = _ScrImg.new("RGBA", (450, 450), (0,0,0,0)); _sp = _scr.load()
        for _sy in range(450):
            for _sx in range(450):
                _sr = (((_sx-225)/210)**2 + ((_sy-225)/230)**2) ** 0.5
                if _sr < 1: _sp[_sx, _sy] = (0, 0, 0, int(230 * (1 - _sr**2)))
        img.paste(_scr, (0, 0), _scr)
        d = ImageDraw.Draw(img); d._image = img
    elif dial == "concentric":
        # Minute/second numerals and ticks live in ring_min/ring_sec
        # PNGs (rotated live by Transform); bg only keeps the pill.
        d.rounded_rectangle([288,186,470,264], radius=39, outline=(110,108,102,255), width=3)
    elif dial in ("adventure","expedition"):
        ring = (216,234,211,255) if dial=="expedition" else (180,180,184,255)
        if dial == "adventure":
            # Exact bitmaps (aapt2): cardinal_ticks res/cx.png and
            # small_ticks res/JM.png, both 384x384 xhdpi full-face.
            # Opaque r178-189 (cardinal, 12) / r181-189 (small, 60)
            # of centre 192, x450/384: cardinal r209-221 len13 w4,
            # small r212-221 len9 w3.
            for _m in range(60):
                _a = math.radians(_m * 6 - 90)
                d.line([225 + 212 * math.cos(_a), 225 + 212 * math.sin(_a), 225 + 221 * math.cos(_a), 225 + 221 * math.sin(_a)], fill=(150,150,156,255), width=3)
            for _m in range(12):
                _a = math.radians(_m * 30 - 90)
                d.line([225 + 209 * math.cos(_a), 225 + 209 * math.sin(_a), 225 + 221 * math.cos(_a), 225 + 221 * math.sin(_a)], fill=(228,228,228,255), width=4)
        else:
            # Expedition outer bezel: dim minor ticks, pale hour ticks
            # (stock indices: rect 4x16 active, small ticks dim).
            _ticks(d, (58,68,58,255), r_out=216, major=14, minor=7, wmaj=2, wmin=1)
            _ticks(d, (150,170,148,255), r_out=216, major=14, minor=7, wmaj=3, wmin=1, only_major=True)
        d.ellipse([35,35,415,415], outline=(90,96,92,255), width=3)
        if dial == "adventure":
            d.polygon([(225,14),(213,32),(237,32)], fill=(228,228,228,255))
            d.rounded_rectangle([197,80,253,110], radius=9, fill=(178,178,183,255))
            for (dx, dy) in [(55,225),(395,225),(225,398)]:
                d.ellipse([dx-5,dy-5,dx+5,dy+5], fill=(120,120,124,255))
        if dial == "expedition":
            # Inner seconds ring (456: bezel-inner 334, textArc r152 font18 -> 450: r165/150, font18):
            # dark band + 30 numerals every 2s, clockwise from top.
            d.ellipse([60,60,390,390], fill=(45,49,45,255)); d.ellipse([92,92,358,358], fill=(18,18,18,255))
            for _m in range(60):
                _a = math.radians(_m * 6 - 90)
                d.line([225 + 156 * math.cos(_a), 225 + 156 * math.sin(_a), 225 + 163 * math.cos(_a), 225 + 163 * math.sin(_a)], fill=(100,115,102,255), width=2)
            for _v in range(0, 60, 2):
                _a = math.radians(_v * 6 - 90); _x, _y = 225 + 150 * math.cos(_a), 225 + 150 * math.sin(_a)
                _tangential_label(d, f"{_v:02d}", 150, _v * 6, 13, (132,148,134,255))
            _arc_text(d, "SECONDS", 131, 5, 13, (150,168,152,255))
            # Cardinal markers (stock 456, x0.98684): top inverted
            # triangle 44x35 at y40 with centre dot, side/bottom
            # cardinal-arrow discs r14 at 37px from the edge with a
            # small inward arrow (16px), not oversized edge discs.
            d.polygon([(211,22),(239,22),(225,47)], fill=(165,195,160,255)); d.ellipse([221,29,229,37], fill=(27,29,27,255))
            d.ellipse([211,399,239,427], fill=(36,46,36,255)); d.polygon([(225,406),(218,420),(232,420)], fill=(230,240,230,255))
            for _sx, _flip in [(37,1),(413,-1)]:
                d.ellipse([_sx-14,211,_sx+14,239], fill=(36,46,36,255)); d.polygon([(_sx+6*_flip,225),(_sx-6*_flip,217),(_sx-6*_flip,233)], fill=(230,240,230,255))
            # No compass/degree ring or painted arc tracks: the
            # outer arcs are live arc complication slots.
        _dy = 209 if dial == "adventure" else 205
        if dial == "expedition":
            for (_x0, _x1) in [(91,187),(196,254),(263,359)]:
                d.rounded_rectangle([_x0,204,_x1,242], radius=10, fill=(0,0,0,255), outline=(95,110,95,255), width=2)
            d.line([225,242,225,310], fill=(95,110,95,255), width=3)  # DialDivider vertical (digital)
            d.rounded_rectangle([293,182,332,212], radius=10, fill=(196,206,196,255))
        else:
            d.rounded_rectangle([60,_dy,115,_dy+31], radius=8, fill=(68,68,68,255))
            d.rounded_rectangle([135,_dy,294,_dy+31], radius=8, fill=(68,68,68,255))
            d.rounded_rectangle([311,_dy,390,_dy+31], radius=8, fill=(68,68,68,255))
            d.line([116,_dy+16,134,_dy+16], fill=(68,68,68,255), width=2); d.line([295,_dy+16,310,_dy+16], fill=(68,68,68,255), width=2)
    elif dial == "corsa":
        # rushhour minute-digit (digital_clock.defs): font28@480 color-a
        # #9da8b2 at r190@480 -> size26 r178 @450, tangential, opponent
        # pair per section; no numeral at top (top-triangle sits there).
        _ticks(d, (122,131,141,255), r_out=222, major=12, minor=6)
        _numerals(d, [(f"{h*5:02d}", h % 12) for h in range(1, 12)], 190, 28, (233,236,242,255), rotate=True)
        # Even-second numerals live only on the rotating sec_bezel
        # (live PartImage), never duplicated as static bg art.
        # Digital pill only: centred on the live DigitalClock box
        # (71,150,124x64, centre 133,182). Bulbs, hour disc, date and
        # seconds pills are live slot/PartDraw elements, not bg art.
        d.rounded_rectangle([71,150,195,214], radius=30, fill=(31,32,36,255))
    elif dial == "curry":
        # Rim quadrant arcs are complication slots: their track and
        # progress live only inside the slots' <Complication> layouts
        # (see watchface()), never baked into bg.png.  An EMPTY slot
        # therefore paints no rim segment at all.
        # Hour dial (dial_hours.png 416 @480 -> 390 @450, centre):
        # hour ticks r196, numerals at r156 in color-b, light weight.
        _ticks(d, (235,235,235,255), r_out=196, major=16, minor=5, wmaj=5, wmin=3)
        _numerals(d, [(str(h), h % 12) for h in range(1,13)], 156, 26, (190,183,172,255), weight=600, stroke=0)
        # Minute dial (dial_minutes.png 256x195 @480, centre offset
        # +30.5 down -> centre (225,254) @450): only 10..50 on the
        # lower arc, in color-c; no 5/60 at the top.
        for _lab, _mx, _my in [("10",302,195),("15",316,237),("20",297,279),("25",260,308),("30",225,322),("35",185,308),("40",152,279),("45",138,237),("50",157,195)]:
            _center_text(d, (_mx, _my), _lab, _font(19), (231,224,211,255))
    elif dial == "modular":
        # Stock: only the day number sits in a pill (x200 y36 w140 h42
        # container on the 480 scaler); the weekday is plain text.
        d.rounded_rectangle([231,52,280,90], radius=8, fill=(47,49,54,255))
    elif dial in ("active","reveal","boldutility","largescale","track"):
        if dial == "largescale":
            pass  # ring + dot + heart are drawn by the slot layout / preview
        elif dial == "track":
            pass  # perimeter tracker arc lives in track_arc_slot(); bg must not fake progress
        elif dial == "boldutility":
            pass  # seconds circle is a live PartDraw (see watchface())
        elif dial == "reveal":
            pass  # simple-rect is a live PartDraw (see watchface())
        # Bulb discs/rings live in the slot layouts (comp_types bulb=),
        # not bg.png.  Active's clock pill is likewise a WFF element
        # (see watchface()), not bg paint: bg stays plain black, the
        # stock background colour.
    elif dial in ("downtime","bedtime","school"):
        pass  # mode arc text is live PartText letters (flavour-coloured)
    if slug == "abstract":
        pass  # Stock default tick style is "none" (ilk.java:7): no tick ring/frame/markers in default dial
    if slug == "create":
        d.polygon([(225,26),(236,47),(256,58),(236,69),(225,90),(214,69),(194,58),(214,47)], fill=(214,232,140,255))  # sparkle centre traced (224,58)
    # OWNER RULE: bg.png paints no complication slot disc, ring or
    # interior for any face, and no slot zone is cleared either: the
    # dial's own art continues through every zone (see
    # _clear_slot_zones), every slot's disc/ring/value lives only
    # inside its <Complication> layout, so an EMPTY slot renders
    # nothing over the uninterrupted dial.
    if dial == "colorform":
        pass  # stock dial is black behind the digit images; no date pill/sparkles
    if slug in K1_BG_ANNULUS:
        # K1: traced ring/tick ink (measured colour cells clipped to
        # the static annulus) over the generator dial; see K1_CELLS.
        from PIL import Image as _KImg, ImageDraw as _KDraw
        _r0, _r1 = K1_BG_ANNULUS[slug]
        _km = _KImg.new("L", (450, 450), 0); _kd = _KDraw.Draw(_km)
        _kd.ellipse([225 - _r1, 225 - _r1, 225 + _r1, 225 + _r1], fill=255)
        _kd.ellipse([225 - _r0, 225 - _r0, 225 + _r0, 225 + _r0], fill=0)
        # Clip further to the generator dial's own ink (grown 3px):
        # the mosaic recolours traced ring/tick ink only, so preview
        # hands, labels and bulb art that cross the annulus at the
        # preview time never leak into the live dial.
        from PIL import ImageFilter as _KFil
        _gink = img.convert("L").point(lambda v: 255 if v > 10 else 0).filter(_KFil.GaussianBlur(1))
        _km = _KImg.composite(_km, _KImg.new("L", (450, 450), 0), _gink)
        _kmoz = _k1_mosaic(slug)
        img.paste(_kmoz, (0, 0), _km); d = ImageDraw.Draw(img); d._image = img
    img = _traced_bg(slug, img)
    img = _clear_slot_zones(slug, img)
    return _png_bytes(img)
def _bez(p0, p1, p2, p3, n=20):
    return [tuple((1-t)**3*p0[k] + 3*(1-t)**2*t*p1[k] + 3*(1-t)*t*t*p2[k] + t**3*p3[k] for k in (0, 1)) for t in [i/n for i in range(n + 1)]]
def _quad(p0, p1, p2, n=16):
    return [tuple((1-t)**2*p0[k] + 2*(1-t)*t*p1[k] + t*t*p2[k] for k in (0, 1)) for t in [i/n for i in range(n + 1)]]
def _glyph_tile(w, h, draw_fn, ss=4):
    from PIL import Image, ImageDraw
    tile = Image.new("RGBA", (max(2, int(w*ss)), max(2, int(h*ss))), (0, 0, 0, 0))
    td = ImageDraw.Draw(tile)
    draw_fn(td, ss, tile.width, tile.height)
    return tile.resize((max(2, int(w)), max(2, int(h))), Image.LANCZOS)
def _paste_glyph(d, tile, cx, cy):
    d._image.paste(tile, (int(cx - tile.width/2), int(cy - tile.height/2)), tile)
def _heart_points(w, h):
    # Material favorite path (24x24) sampled as cubics.
    def S(x, y): return (x/24*w, y/24*h)
    pts = []
    pts += _bez(S(12, 21.35), S(12, 21.35), S(10.55, 20.03), S(10.55, 20.03))
    pts += _bez(S(10.55, 20.03), S(5.4, 15.36), S(2, 12.28), S(2, 8.5))
    pts += _bez(S(2, 8.5), S(2, 5.42), S(4.42, 3), S(7.5, 3))
    pts += _bez(S(7.5, 3), S(9.24, 3), S(10.91, 3.81), S(12, 5.09))
    pts += _bez(S(12, 5.09), S(13.09, 3.81), S(14.76, 3), S(16.5, 3))
    pts += _bez(S(16.5, 3), S(19.58, 3), S(22, 5.42), S(22, 8.5))
    pts += _bez(S(22, 8.5), S(22, 12.28), S(18.6, 15.36), S(13.45, 20.03))
    pts += _bez(S(13.45, 20.03), S(12, 21.35), S(12, 21.35), S(12, 21.35))
    return pts
def _heart(d, cx, cy, r, color):
    # Proper heart path (Material favorite), r = half-width.
    w, h = 2*r, 1.9*r
    tile = _glyph_tile(w, h, lambda td, ss, W, H: td.polygon([(x*ss, y*ss) for x, y in _heart_points(W/ss, H/ss)], fill=color))
    _paste_glyph(d, tile, cx, cy)
def _heart_outline(d, cx, cy, r, color, width=2):
    w, h = 2*r, 1.9*r
    def _dr(td, ss, W, H):
        pts = [(x*ss, y*ss) for x, y in _heart_points(W/ss, H/ss)]
        td.line(pts + [pts[0]], fill=color, width=max(2, int(width*ss)), joint="curve")
        # ECG notch inside, as in the stock arc heart icon.
        y0 = H*0.52
        td.line([(W*0.22, y0), (W*0.40, y0), (W*0.48, y0 - H*0.10), (W*0.56, y0 + H*0.06), (W*0.64, y0), (W*0.80, y0)], fill=color, width=max(2, int(width*ss*0.8)))
    _paste_glyph(d, _glyph_tile(w, h, _dr), cx, cy)
def _sparkle_points(w, h):
    pts = []
    pts += _quad((w/2, 0), (w*0.60, h*0.40), (w, h/2))
    pts += _quad((w, h/2), (w*0.60, h*0.60), (w/2, h))
    pts += _quad((w/2, h), (w*0.40, h*0.60), (0, h/2))
    pts += _quad((0, h/2), (w*0.40, h*0.40), (w/2, 0))
    return pts
def _sparkle(d, cx, cy, w, h, color):
    tile = _glyph_tile(w, h, lambda td, ss, W, H: td.polygon([(x*ss, y*ss) for x, y in _sparkle_points(W/ss, H/ss)], fill=color))
    _paste_glyph(d, tile, cx, cy)
def _sparkle_gradient(d, cx, cy, w, h):
    from PIL import Image
    mask = _glyph_tile(w, h, lambda td, ss, W, H: td.polygon([(x*ss, y*ss) for x, y in _sparkle_points(W/ss, H/ss)], fill=(255, 255, 255, 255)))
    tile = Image.new("RGBA", mask.size, (0, 0, 0, 0)); px = tile.load(); W, H = mask.size
    for yy in range(H):
        for xx in range(W):
            fx, fy = xx/max(W-1, 1), yy/max(H-1, 1)
            dx_, dy_ = fx - 0.5, fy - 0.5
            wt = max(0.0, -dy_); wb = max(0.0, dy_); wl = max(0.0, -dx_); wr = max(0.0, dx_)
            tot = 0.7 + wt + wb + wl + wr
            r_ = (70*0.7 + 255*wt + 50*wb + 255*wl + 70*wr) / tot
            g_ = (135*0.7 + 90*wt + 205*wb + 200*wl + 160*wr) / tot
            b_ = (255*0.7 + 80*wt + 120*wb + 60*wl + 255*wr) / tot
            px[xx, yy] = (int(r_), int(g_), int(b_), 255)
    tile.putalpha(mask.split()[3]); _paste_glyph(d, tile, cx, cy)
def _fit_heart(d, cx, cy, w):
    from PIL import Image
    h = w*0.88
    mask = _glyph_tile(w, h, lambda td, ss, W, H: td.polygon([(x*ss, y*ss) for x, y in _heart_points(W/ss, H/ss)], fill=(255, 255, 255, 255)))
    tile = Image.new("RGBA", mask.size, (49, 134, 255, 255)); px = tile.load(); W, H = mask.size
    for yy in range(H):
        for xx in range(W):
            # Fit heart quadrants measured on orig: blue->green
            # across the top, yellow->red across the bottom.
            fx = xx/max(W-1, 1); fy = yy/max(H-1, 1)
            if fy < 0.5:
                px[xx, yy] = (int(49 + (30-49)*fx), int(134 + (200-134)*fx), int(255 + (110-255)*fx), 255)
            else:
                px[xx, yy] = (int(255 + (252-255)*fx), int(200 + (65-200)*fx), int(60 + (61-60)*fx), 255)
    tile.putalpha(mask.split()[3]); _paste_glyph(d, tile, cx, cy)
def _runner(d, cx, cy, size, color, color2=None):
    c2 = color2 or color
    def _dr(td, ss, W, H):
        def P(x, y): return (x*W, y*H)
        def L(a, b, col, wd=0.15):
            td.line([P(*a), P(*b)], fill=col, width=max(2, int(wd*W)), joint="curve")
            for p_ in (a, b): td.ellipse([p_[0]*W-wd*W/2, p_[1]*H-wd*W/2, p_[0]*W+wd*W/2, p_[1]*H+wd*W/2], fill=col)
        # back limbs (lighter), then torso, then front limbs: straight
        # back arm/leg reaching left, front leg driving down (stock pose)
        L((0.55, 0.35), (0.16, 0.42), c2, 0.13)
        L((0.40, 0.55), (0.24, 0.68), c2, 0.13); L((0.24, 0.68), (0.08, 0.60), c2, 0.13)
        L((0.55, 0.35), (0.40, 0.55), color, 0.16)
        L((0.55, 0.35), (0.74, 0.52), color, 0.13); L((0.74, 0.52), (0.86, 0.40), color, 0.13)
        L((0.40, 0.55), (0.64, 0.68), color, 0.13); L((0.64, 0.68), (0.74, 0.90), color, 0.13)
        td.ellipse([0.61*W, 0.09*H, 0.83*W, 0.31*H], fill=color)
    _paste_glyph(d, _glyph_tile(size, size, _dr), cx, cy)
def _cloud(d, cx, cy, w, color):
    h = w*0.62
    def _dr(td, ss, W, H):
        td.ellipse([W*0.08, H*0.38, W*0.50, H*0.98], fill=color); td.ellipse([W*0.32, H*0.08, W*0.78, H*0.98], fill=color); td.ellipse([W*0.58, H*0.34, W*0.96, H*0.98], fill=color); td.rectangle([W*0.08, H*0.62, W*0.96, H*0.98], fill=color)
    _paste_glyph(d, _glyph_tile(w, h, _dr), cx, cy)
def _drop(d, cx, cy, size, color):
    def _dr(td, ss, W, H):
        pts = _bez((W/2, 0), (W/2, 0), (W*0.92, H*0.58), (W*0.92, H*0.62), 12) + _bez((W*0.92, H*0.62), (W*0.92, H*0.92), (W*0.72, H), (W/2, H), 12) + _bez((W/2, H), (W*0.28, H), (W*0.08, H*0.92), (W*0.08, H*0.62), 12) + _bez((W*0.08, H*0.62), (W*0.08, H*0.58), (W/2, 0), (W/2, 0), 12)
        td.polygon(pts, fill=color)
    _paste_glyph(d, _glyph_tile(size, size*1.15, _dr), cx, cy)
def _shoe_glyph(d, cx, cy, w, color):
    h = w*0.55
    def _dr(td, ss, W, H):
        pts = [(W*0.02, H*0.78), (W*0.06, H*0.52), (W*0.28, H*0.30), (W*0.48, H*0.34), (W*0.72, H*0.48), (W*0.96, H*0.66), (W*0.98, H*0.78)]
        td.polygon(pts, fill=color); td.rounded_rectangle([0, H*0.74, W, H*0.94], radius=H*0.08, fill=color)
    _paste_glyph(d, _glyph_tile(w, h, _dr), cx, cy)
def _shoe(d, cx, cy, color):
    # Side-profile shoe: flat sole, low sloping upper (no centre peak).
    d.polygon([(cx-13, cy+5),(cx-13, cy-1),(cx-5, cy-4),(cx+3, cy-3),(cx+10, cy+1),(cx+13, cy+5)], fill=color)
    d.rectangle([cx-13, cy+5, cx+13, cy+8], fill=color)
# Per-face stock font instances (systemic font fix, 2026-12-07).
# Sources: Koru CSS in /tmp/wff2/assets (<face>/main.css Clock rules,
# filename axes in /tmp/wff2/assets/fonts: <wght>_W<wdth>_R<ROND>,
# RW100=ROND100/wdth100, plain -<wght>=wdth100/ROND0), Jan (jadx)
# typeface assignments in the comments at each SPEC/dial site, and the
# APK font filenames (google_sans_clock_* == a Flex instance: Clock-500
# outlines match Flex wght500/opsz18 near-exactly, checked with
# fontTools). Only the primary Clock/time instance ships per face: a
# WFF face has one font family, so secondary stock fonts (minute,
# arc, complication) are noted where they differ. A static Google
# Sans Bold/Clock need is met by instancing Flex (Bold -> wght700/
# ROND0), never by copying a stock font file.
# Each entry: (stock font name, wght, wdth, ROND, opsz).
FACE_FONT_INSTANCES = {
    "analog":       ("GoogleSansFlex-600_RW100 (Jan default)", 600, 100, 100, 18),
    "pilot":        ("GoogleSansFlex-450_W115_R100_O36 (N1 element-mapped pilot)", 450, 115, 100, 36),
    "concentric":   ("GoogleSans-Clock-500 (N2 element-mapped concentric)", 500, 100, 0, 18),
    "digital_bold": ("google_sans_flex izq.java opsz144/wdth120/wght1000/ROND0 (already shipped)", 1000, 120, 0, 144),
    "modular":      ("GoogleSansFlex-450 (modular Clock)", 450, 100, 0, 18),
    "analog_arcs":  ("GoogleSansFlex-700_RW100 (arc/bulb text)", 700, 100, 100, 18),
    "analog_bold":  ("GoogleSansFlex Rounded wght1000/wdth80/ROND100 (iwy case20)", 1000, 80, 100, 18),
    "pilot_bold":   ("GoogleSansFlex-500_W105_R100 (N1 element-mapped pilot_bold)", 500, 105, 100, 18),
    "adventure":    ("GoogleSansFlex-420_W110_R100 (N3 element-mapped adventure)", 420, 110, 100, 18),
    "field":        ("GoogleSansFlex-700_RW100 (Jan numerals/date)", 700, 100, 100, 18),
    "expedition":   ("GoogleSansFlex-500_RW100 (expedition Clock)", 500, 100, 100, 18),
    "pacific":      ("GoogleSansFlex-600_RW100 (Jan default)", 600, 100, 100, 18),
    "chronograph":  ("GoogleSansFlex-600_R100_W70 (hour markers)", 600, 70, 100, 18),
    "vista":        ("GoogleSansFlex-210_W100 (Jan Artist; digit stem measures 4px at 62px cap height on the stock preview vs 6px at wght300)", 210, 100, 0, 18),
    "large_scale":  ("GoogleSansFlex-600_RW95 (Jan Accessible; '0' ink measures 79px wide / 19px stem at size150 on the stock preview vs 84/20 at wdth100)", 600, 95, 100, 18),
    "bold_utility": ("GoogleSansFlex-stacked wght800/wdth100/ROND100", 800, 100, 100, 18),
    "reveal":       ("GoogleSansFlex-450 (reveal Clock)", 450, 100, 0, 18),
    "prime":        ("GoogleSans-Bold -> Flex wght700/ROND0 (jtn case0)", 700, 100, 0, 18),
    "corsa":        ("GoogleSansFlex-600_R100_W60 (rushhour Clock)", 600, 60, 100, 18),
    "rotation":     ("GoogleSans-Bold -> Flex wght700/ROND0 (jse cases 5-8)", 700, 100, 0, 18),
    "create":       ("GoogleSansFlex-stacked wght800/wdth100/ROND100 (bananafonts)", 800, 100, 100, 18),
    "active":       ("GoogleSansFlex-700_RW100 (active filled Clock)", 700, 100, 100, 18),
    "bedtime":      ("GoogleSansFlex-800_W110_R100 (bedtimemode Clock; arc: -800_W90)", 800, 110, 100, 18),
    "downtime":     ("GoogleSansFlex-550_RW100 (downtimemode Clock)", 550, 100, 100, 18),
    "school":       ("GoogleSansFlex-1000_W110_R100 (schoolmode Clock; arc: -1000_W95)", 1000, 110, 100, 18),
    "track":        ("GoogleSansFlex-620_W110_R100 (Jan Track2, preview-matched)", 620, 110, 100, 18),
    "time_in_time": ("GoogleSansFlex-700_RW100 (Jan bulbs/date)", 700, 100, 100, 18),
    "abstract":     ("GoogleSansFlex-600_RW100 (Jan default)", 600, 100, 100, 18),
    "arts_culture": ("GoogleSansFlex-600_R52_W120 (artsandculture clocks)", 600, 120, 52, 18),
    "colorform":    ("GoogleSansFlex-stacked wght800/wdth100/ROND100 (bananafonts)", 800, 100, 100, 18),
    "shapes":       ("GoogleSansFlex-700_RW100 (Jan bulb text)", 700, 100, 100, 18),
    "ink":          ("GoogleSansFlex-600_RW100 (Jan numerals/bulbs)", 600, 100, 100, 18),
    "weave":        ("GoogleSansFlex-550_W30 (tubes vertical Clock)", 550, 30, 0, 18),
    "curry":        ("GoogleSansFlex-650_RW100 (scanalog filled Clock; wght650 matches stock numeral ink)", 650, 100, 100, 18),
}
BF_FACES = {"arts_culture", "bedtime", "create", "digital_bold", "downtime", "large_scale", "rotation", "school", "vista"}
BF_USE_FACES = {"digital_bold", "school"}
_CUR_SLUG = [None]
BF_SIZES = {"bedtime": 120, "downtime": 131, "school": 131, "digital_bold": 172, "create": 152}
_BF_ACTIVE = [None]
_BF_CACHE = {}
def _face_font_file(slug):
    return "facefont-" + slug.replace("_", "") + ".ttf"
def _ttf_tables_equal(path_a, bytes_b):
    # Compare SFNT tables ignoring head.modified and head.checkSumAdjustment
    # so unchanged font instances do not churn timestamps on every regen.
    if not os.path.exists(path_a): return False
    bytes_a = open(path_a, "rb").read()
    if bytes_a == bytes_b: return True
    try:
        import io
        from fontTools.ttLib import TTFont
        fa, fb = TTFont(io.BytesIO(bytes_a)), TTFont(io.BytesIO(bytes_b))
        tags = (set(fa.keys()) | set(fb.keys())) - {"GlyphOrder"}
        for tag in tags:
            if tag not in fa or tag not in fb: return False
            da, db = fa.getTableData(tag), fb.getTableData(tag)
            if da == db: continue
            if tag == "head" and len(da) == len(db):
                if da[:8] + da[12:28] + da[36:] == db[:8] + db[12:28] + db[36:]:
                    continue
            return False
        return True
    except Exception:
        return False
def _write_ttf_if_changed(path, blob):
    if _ttf_tables_equal(path, blob): return
    write(path, blob)
def _build_face_font_bytes(slug):
    src = "/tmp/GoogleSansFlex.ttf"
    if slug == "digital_bold" or not os.path.exists(src):
        return open(os.path.join(ROOT, "fonts", _face_font_file(slug)), "rb").read()
    import io
    from fontTools.ttLib import TTFont
    from fontTools.varLib.instancer import instantiateVariableFont
    from fontTools import subset as _subset
    _stock, wght, wdth, rond, opsz = FACE_FONT_INSTANCES[slug]
    unicodes = list(range(0x20, 0x7F)) + [0xB0, 0xD7, 0x2013, 0x2014, 0x2019, 0x201C, 0x201D, 0x2026]
    font = TTFont(src)
    instantiateVariableFont(font, {"opsz": opsz, "wdth": wdth, "wght": wght, "ROND": rond, "slnt": 0}, inplace=True)
    opts = _subset.Options(layout_features="*", name_IDs="*", notdef_outline=True)
    st = _subset.Subsetter(options=opts); st.populate(unicodes=unicodes); st.subset(font)
    buf = io.BytesIO(); font.save(buf)
    return buf.getvalue()

def ensure_face_fonts():
    # (Re)build missing fonts/facefont-<slug>.ttf from the variable source by
    # pinning the face's instance and subsetting to the shipped charset.
    # Existing shared font cache files are kept unless absent.
    src = "/tmp/GoogleSansFlex.ttf"
    if not os.path.exists(src): return
    for slug in FACE_FONT_INSTANCES:
        if slug == "digital_bold": continue
        _out = os.path.join(ROOT, "fonts", _face_font_file(slug))
        if os.path.exists(_out): continue
        write(_out, _build_face_font_bytes(slug))

_INST_FONT_CACHE = {}
def _inst_font(wght, wdth, rond, size, opsz=18):
    # Preview/bg-only per-element instance from the same variable
    # source as the face fonts (stock faces render some elements
    # with a different instance than the shipped Clock font; the
    # device keeps one family per face, so this never changes the
    # shipped font file).
    key = (wght, wdth, rond, size, opsz)
    if key in _INST_FONT_CACHE: return _INST_FONT_CACHE[key]
    font = None
    src = "/tmp/GoogleSansFlex.ttf"
    if os.path.exists(src):
        try:
            import io
            from fontTools.ttLib import TTFont
            from fontTools.varLib.instancer import instantiateVariableFont
            from PIL import ImageFont
            f = TTFont(src)
            instantiateVariableFont(f, {"opsz": opsz, "wdth": wdth, "wght": wght, "ROND": rond, "slnt": 0}, inplace=True)
            buf = io.BytesIO(); f.save(buf); buf.seek(0)
            font = ImageFont.truetype(buf, size)
        except Exception:
            font = None
    if font is None: font = _font(size)
    _INST_FONT_CACHE[key] = font
    return font

_FONT_SLUG = [None]
_ELEM_FONT = [None]  # (wght, wdth, rond, opsz) per-element instance override for _font
def _font(size, bold=True, weight=None):
    if _ELEM_FONT[0] is not None:
        return _inst_font(*_ELEM_FONT[0][:3], size, opsz=_ELEM_FONT[0][3])
    # Preview text must render with the same instance the device
    # gets: the per-face instanced file. `weight` is kept for call
    # compatibility but ignored - the instance IS the weight (stock
    # faces ship one instance; WFF has one family per face).
    from PIL import ImageFont
    names = [
        os.path.join(ROOT, "fonts", _face_font_file(_FONT_SLUG[0])) if _FONT_SLUG[0] in FACE_FONT_INSTANCES else None,
        "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf" if bold
        else "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
        "/usr/share/fonts/google-droid-sans-fonts/DroidSans-Bold.ttf" if bold
        else "/usr/share/fonts/google-droid-sans-fonts/DroidSans.ttf",
    ]
    for n in names:
        if n and os.path.exists(n):
            return ImageFont.truetype(n, size)
    return ImageFont.load_default()

def _rgba(color):
    return tuple(int(color[i:i + 2], 16) for i in (1, 3, 5, 7))

def _center_text(draw, xy, text, font, fill, stroke=0):
    box = draw.textbbox((0, 0), text, font=font, stroke_width=stroke)
    draw.text((xy[0] - (box[2] - box[0]) / 2 - box[0], xy[1] - (box[3] - box[1]) / 2 - box[1]),
              text, font=font, fill=fill, stroke_width=stroke, stroke_fill=fill)

def _glyph_text(d, xy, text, size, color, weight=1000, stroke=0, stretch=1.0, thin=0):
    # Stock digit glyphs rendered with the face's shipped instance
    # (FACE_FONT_INSTANCES; e.g. school/bedtime Clock fonts are
    # GoogleSansFlex-1000_W110 / -800_W110_R100 in the Koru CSS).
    # Tile-render then paste so preview and bg share it.
    from PIL import Image, ImageDraw
    font = _font(size, weight=weight)
    pad = stroke + 6
    tile = Image.new("RGBA", (int(font.getlength(text)) + pad * 2, size + pad * 2), (0, 0, 0, 0))
    td = ImageDraw.Draw(tile)
    _center_text(td, (tile.width / 2, tile.height / 2), text, font, color, stroke=stroke)
    if thin:
        from PIL import ImageFilter
        tile.putalpha(tile.split()[3].filter(ImageFilter.MinFilter(thin)))
    if stretch != 1.0:
        tile = tile.resize((int(tile.width * stretch), tile.height), Image.BICUBIC)
    d._image.paste(tile, (int(xy[0] - tile.width / 2), int(xy[1] - tile.height / 2)), tile)

def _paste_traced_96(d, cx, cy, w, h, color, flip=False):
    # Traced closed-loop 9 (6 = the same form rotated 180): the stock
    # dial glyphs are closed bowls with a hooked tail, a form the Flex
    # instance does not have (its 9 is an open diagonal; IoU 0.47 vs
    # 0.53 for this own polygon+ellipse tracing of the stock ink).
    from PIL import Image, ImageDraw
    ss = 4; W, H = int(w * ss), int(h * ss)
    m = Image.new("L", (W, H), 0); md = ImageDraw.Draw(m)
    md.ellipse([0.02 * W, 0.04 * H, 0.98 * W, 0.60 * H], fill=255)
    _tail = [(0.68, 0.28), (0.97, 0.36), (0.95, 0.64), (0.80, 0.85), (0.54, 0.99), (0.18, 0.98), (0.05, 0.88), (0.20, 0.75), (0.46, 0.79), (0.66, 0.65), (0.68, 0.44)]
    md.polygon([(x * W, y * H) for x, y in _tail], fill=255)
    md.ellipse([0.20 * W, 0.15 * H, 0.80 * W, 0.50 * H], fill=0)
    if flip: m = m.rotate(180)
    m = m.resize((int(w), int(h)), Image.LANCZOS)
    tile = Image.new("RGBA", (int(w), int(h)), color)
    tile.putalpha(m)
    d._image.paste(tile, (int(cx - w / 2), int(cy - h / 2)), tile)

def _hand(draw, cx, cy, deg, length, width, fill):
    # Match the live hand_png shape: a rounded bar whose tip semicircle
    # ends exactly at length (no extra radius beyond the tip).
    a = math.radians(deg - 90)
    ux, uy = math.cos(a), math.sin(a); hw = width / 2
    tx, ty = cx + (length - hw) * ux, cy + (length - hw) * uy
    draw.line([cx - 4*ux, cy - 4*uy, tx, ty], fill=fill, width=int(width))
    draw.ellipse([tx - hw, ty - hw, tx + hw, ty + hw], fill=fill)
    draw.ellipse([cx - hw, cy - hw, cx + hw, cy + hw], fill=fill)
    ux, uy = math.cos(a), math.sin(a); hw = width / 2
    tx, ty = cx + (length - hw) * ux, cy + (length - hw) * uy
    draw.line([cx - 4*ux, cy - 4*uy, tx, ty], fill=fill, width=int(width))
    draw.ellipse([tx - hw, ty - hw, tx + hw, ty + hw], fill=fill)
    draw.ellipse([cx - hw, cy - hw, cx + hw, cy + hw], fill=fill)

def preview_png(slug, is_digital, accent):
    # Bitmap preview (res/drawable/preview.png): the dial background
    # plus the dynamic elements at PREVIEW_TIME 10:09:36 and sample
    # complication values, mirroring the original faces' previews.
    from PIL import Image, ImageDraw
    _FONT_SLUG[0] = slug
    img = Image.open(__import__("io").BytesIO(bg_png(slug))).convert("RGBA")
    d = ImageDraw.Draw(img); d._image = img
    spec = SPEC[slug]; W = (255,255,255,255)
    if slug == "weave":
        # Stock vertical-clock scrim: a soft black radial behind the
        # digits, dimming the pill field at the centre.
        from PIL import Image as _ScrImg
        _scr = _ScrImg.new("RGBA", (450, 450), (0,0,0,0)); _sp = _scr.load()
        for _sy in range(450):
            for _sx in range(450):
                _sr = (((_sx-225)/210)**2 + ((_sy-225)/230)**2) ** 0.5
                if _sr < 1: _sp[_sx, _sy] = (0, 0, 0, int(230 * (1 - _sr**2)))  # orig centre pill field reads near-black behind the digits
        img.paste(_scr, (0, 0), _scr); d = ImageDraw.Draw(img); d._image = img
    if slug == "time_in_time":
        d.ellipse([12,89,284,361], fill=(38,30,35,255))  # live main disc, under the hands
    _flav = {o[0]: o[2] for o in spec.get("flavor_opts", [])}
    _defcol = C(_flav[spec.get("flavor_default", spec["flavor_opts"][0][0])].split()[0]) if _flav else W
    if slug == "concentric":
        from PIL import Image as _Img
        _sec = _Img.open(__import__("io").BytesIO(ring_png("ring_sec"))).rotate(-216, resample=_Img.BICUBIC, center=(225,225))
        _min = _Img.open(__import__("io").BytesIO(ring_png("ring_min"))).rotate(-58, resample=_Img.BICUBIC, center=(225,225))
        img.paste(_sec, (0,0), _sec); img.paste(_min, (0,0), _min)
        # Ring digits travel counter-clockwise (concentric20 digit
        # positions): theta(v) = offset - 6v clockwise from top, seconds
        # offset 300 at r198, minutes offset 165 at r124 (456 -> 450).
        for _off, _r, _col, _fs in [(306, 210, (208,212,216,255), 19), (148, 114, (198,206,214,255), 20)]:  # offsets 90+216 sec, 90+57.6 min at 10:09:36
            for _h in range(12):
                _v = _h * 5; _th = math.radians(_off - _v * 6)
                _center_text(d, (225 + _r * math.sin(_th), 225 - _r * math.cos(_th)), f"{_v:02d}", _font(_fs), _col)
        d.rounded_rectangle([288,186,470,264], radius=39, fill=(0,0,0,255), outline=(110,108,102,255), width=3)
    if slug == "bedtime":
        _defcol = (165,40,63,255)  # stock preview time core (149,36,57) at the .9 opacity the preview draws (_ma=230 below)
    if slug in ("bedtime", "downtime", "school"):
        # Top arc measured on the stock previews: text, letter-centre
        # radius and angular step (bedtime 149/8.2deg, downtime
        # 151/10.3deg, school 145/8.1deg). Bedtime arc ink is the
        # time colour at complication opacity .8: core (125,30,47).
        _mt = {"bedtime": ("BEDTIME",149,30,0.90,230,-2,False), "downtime": ("DOWNTIME",148,25,1.31,225,1.9,True), "school": ("SCHOOL",145,26,1.07,221,0,True)}[slug]  # downtime arc 28@480 -> 26@450; bedtime keeps uniform-angle placement (measured letter centres are near-uniform; advance placement scored worse)
        _arccol = (125,30,47,255) if slug == "bedtime" else _defcol
        _arc_text(d, _mt[0], _mt[1], 0, _mt[2], _arccol, spacing=_mt[3], cy=_mt[4], font=_mode_arc_font(slug, _mt[2]), letter_spacing=_mt[5], advance=_mt[6], stroke=0)
        if slug == "downtime":
            # Stock username arc (r -140@480 -> letter centres 131,
            # step 9.5deg measured); the linear steps sample is drawn
            # at the end of preview_png like school's.
            _arc_text(d, "MAGGIE", 128, 180, 25, _defcol, flip=True, spacing=1.05, font=_mode_arc_font(slug, 25), letter_spacing=1.9, stroke=0)
    kind_sample = {"hr": "68", "steps": "5,275", "weather": "28°", "sec": "36", "generic": "68", "comp_hr": "68", "comp_steps": "5,275", "ring_hr": "68"}
    arc_sample = {"modular": ["78", "52-137", "5,275", "70"], "bold_utility": ["100", "5,275", "68", "28°"], "concentric": ["28°", "68", "0.85", "65"], "expedition": ["28°", "100", "0.85", "65"]}
    if slug in ("modular", "active", "bold_utility", "concentric", "expedition"):
        _size, _thick, _col = {"modular": (432, 11, [(103,255,139,255),(255,90,90,255),(103,255,139,255),(255,230,100,255)]), "active": (430, 13, (255,126,156,255)), "bold_utility": (438, 14, (96,103,167,255)), "concentric": (355, 4, (216,196,172,255)), "expedition": (379, 6, (197,254,75,255))}[slug]
        _cols = _col if isinstance(_col, list) else [_col] * 4
        _x0 = 225 - _size // 2; _r = _size / 2 - _thick / 2
        if slug in ("active", "expedition"):
            # Stock preview rim arcs (measured from orig, angles from
            # north clockwise, PIL = angle-90): the progress segment
            # starts ~15deg into the quadrant (value text/icon zone),
            # then the dark track runs to the quadrant end. Active
            # track is the bulb disc colour; Expedition has no track.
            _prog = {"active": [(33, 43), (118, 152), (208, 228), (298, 338)],
                     "expedition": [(50, 65), (126, 166), (220, 256), (303, 346)]}[slug]
            _darkend = [68, 162, 240, 342]
            for _q in range(4):
                _s = _q * 90 + 15; _ps, _pe = _prog[_q]
                if slug == "active":
                    if _q == 3:
                        # NW progress is a gradientArc: light, then bright.
                        d.arc([225-_r, 225-_r, 225+_r, 225+_r], _ps - 90, 320 - 90, fill=(255,189,234,255), width=_thick)
                        d.arc([225-_r, 225-_r, 225+_r, 225+_r], 320 - 90, _pe - 90, fill=(255,126,156,255), width=_thick)
                    else:
                        d.arc([225-_r, 225-_r, 225+_r, 225+_r], _pe - 90, _darkend[_q] - 90, fill=(50,25,31,255), width=_thick)
                        d.arc([225-_r, 225-_r, 225+_r, 225+_r], _ps - 90, _pe - 90, fill=(255,126,156,255), width=_thick)
                else:
                    # Expedition gradient progress (colour stops measured
                    # along each orig arc, 450 scale, centreline r189):
                    # NW head (217,255,196) at 303-317 fading to the
                    # dominant sage (145,174,131); SW tail darkens to
                    # (43,51,38) over its last quarter; NE/SE stay sage.
                    _er = 189
                    _nseg = max(2, (_pe - _ps) // 2)
                    for _si in range(_nseg):
                        _a0 = _ps + (_pe - _ps) * _si / _nseg; _a1 = _ps + (_pe - _ps) * (_si + 1) / _nseg
                        _t = (_si + 0.5) / _nseg
                        if _q == 3:
                            _c = (217,255,196,255) if _t < 0.32 else (145,174,131,255)
                        elif _q == 2:
                            _c = (tuple(int((145,174,131)[_k] + ((43,51,38)[_k] - (145,174,131)[_k]) * max(0.0, (_t - 0.72) / 0.28)) for _k in range(3)) + (255,)) if _t > 0.72 else (145,174,131,255)
                        else:
                            _c = (145,174,131,255)
                        d.arc([225-_er, 225-_er, 225+_er, 225+_er], _a0 - 90, _a1 - 90 + 0.6, fill=_c, width=_thick)
            # Tangential value/max labels just outside the arc
            # (stock textArc), incl. the SE arc the live face omits
            # for the 8-slot cap: the preview draws all four arcs.
            _labs = {"active": [("30", 5, W), ("500", 40, (192,165,255,255)), ("2K", 82, W),
                                ("8", 168, W), ("3.1", 214, W), ("7mi", 262, W), ("77", 300, (255,189,234,255))],
                     "expedition": [("28°", 32, W), ("100", 140, W), ("0.85", 228, W), ("65", 308, W)]}[slug]
            for _txt, _mid, _lc in _labs:
                _arc_text(d, _txt, _r + (-8 if slug == "active" else 12), _mid, 15 if slug == "active" else 16, _lc if slug == "active" else (195,205,195,255), flip=90 < _mid < 270)
        if slug == "bold_utility":
            # Measured progress clusters (stock blue-pixel histogram,
            # 480 scale r220 -> r212 @450 centre, thick14, colour
            # (96,103,167)); no full-quadrant track in stock preview.
            for _ps, _pe in [(30,62),(118,140),(208,256),(312,332)]:
                d.arc([225-_r,225-_r,225+_r,225+_r], _ps-90, _pe-90, fill=(96,103,167,255), width=14)
        for _q in range(4):
            if slug in ("active", "expedition", "bold_utility"): break
            _sw = {"concentric": [55, 55, 63, 63]}.get(slug, [60, 60, 60, 60])[_q]
            _s = _q * 90 + (23 if (slug == "concentric" and _q == 1) else 15); _m = _s + _sw // 2
            # Modular progress extents measured from the stock preview
            # (saturated arc runs at r206-212 per quadrant, same sample
            # data as the live slots): 52/42/42/48deg of the 60deg sweep;
            # the remaining track reads (43,46,53) in the stock preview,
            # not mid-grey.
            _prog = {"modular": [52, 42, 42, 48]}.get(slug, [54] * 4)[_q] if slug in ("bold_utility", "modular") else 44 if slug == "concentric" else 36
            d.arc([225-_r, 225-_r, 225+_r, 225+_r], _s - 90, _s + _sw - 90, fill={"bold_utility": (48,52,90,255), "modular": (43,46,53,255)}.get(slug, (80,80,80,255)), width=_thick)
            d.arc([225-_r, 225-_r, 225+_r, 225+_r], _s - 90, _s + _prog - 90, fill=_cols[_q], width=_thick)
            if slug == "concentric":
                _da = math.radians(_s + _prog - 90); _dx, _dy = 225 + _r * math.cos(_da), 225 + _r * math.sin(_da)
                d.ellipse([_dx-5,_dy-5,_dx+5,_dy+5], fill=(232,195,160,255))
            if slug in ("bold_utility", "modular"):
                _da = math.radians(_s + _prog - 90); _dx, _dy = 225 + _r * math.cos(_da), 225 + _r * math.sin(_da)
                _indr = 10 if slug == "bold_utility" else 7; _inr = 6 if slug == "bold_utility" else 3
                d.ellipse([_dx-_indr,_dy-_indr,_dx+_indr,_dy+_indr], fill=(0,0,0,255)); d.ellipse([_dx-_inr,_dy-_inr,_dx+_inr,_dy+_inr], fill=_cols[_q])
            _a = math.radians(_s + 12 if slug == "modular" else _m); _rt = _r
            _alab = ({"corsa": ["68", "5,275", "28°", "70"]} | arc_sample).get(slug, ["68"]*4)[_q]
            _lr = (_rt - 2) if slug in ("concentric", "modular") else (_rt + 20) if slug == "bold_utility" else (_rt - 18)
            if slug not in ("bold_utility", "modular"): _center_text(d, (225 + _lr * math.sin(_a), 225 - _lr * math.cos(_a)), _alab, _font(20), (232,195,160,255) if slug == "concentric" else W)
    if slug == "reveal":
        d.rounded_rectangle([124,130,327,320], radius=47, fill=(28,31,35,255))  # live simple-rect
        # Stock preview samples (varied providers, not uniform 68):
        # magenta 500, 6:32 PM, green steps, red heart rate,
        # teal weather, blue activity icon.
        _rs = [("500", (255,64,180,255), "drop"), ("6:32", (200,200,210,255), "sun"),
               ("5,275", (110,230,130,255), "shoe"), ("68", (255,90,90,255), "heart"),
               ("28°", (110,200,190,255), None), ("", (110,190,240,255), "runner")]
        for _i, (x, y, s, *k) in enumerate(spec.get("slots", [])):
            _txt, _col, _icon = _rs[_i % len(_rs)]
            _cx, _cy = x+s/2, y+s/2
            # Stock ComplicationBulb (widgets/complication.css +
            # reveal/main.css arc-width 12 @480 -> 11 @450, inset 3):
            # SHORT_TEXT/MONO bulbs sit on a DISC with no ring; ranged
            # bulbs carry a faint background arc + progress arc only.
            if _i in (1, 5):  # 6:32 PM short-text, runner mono: disc only
                d.ellipse([x, y, x+s, y+s], fill=(42,42,46,255))
                if _i == 1:  # sunset arc hint at the top of the disc
                    d.arc([x+4, y+4, x+s-4, y+s-4], -70, -10, fill=(110,112,118,255), width=8)
            else:
                d.arc([x+4, y+4, x+s-4, y+s-4], 0, 360, fill=(52,54,58,255), width=11)
                _swp = [150, 70, 190, 300, 200, 160][_i % 6]
                if _i == 0:  # 500: pink upper-left to bottom, track at top
                    d.arc([x+4, y+4, x+s-4, y+s-4], 95, 235, fill=_col, width=11)
                elif _i in (2,):  # left-side arcs run counter-clockwise from top
                    d.arc([x+4, y+4, x+s-4, y+s-4], -90-_swp, -90, fill=_col, width=11)
                elif _i == 4:  # weather gradient: teal -> green -> blue
                    d.arc([x+4, y+4, x+s-4, y+s-4], -90, 0, fill=(110,220,170,255), width=11)
                    d.arc([x+4, y+4, x+s-4, y+s-4], 0, 60, fill=_col, width=11)
                    d.arc([x+4, y+4, x+s-4, y+s-4], 60, 90, fill=(110,190,240,255), width=11)
                else:
                    d.arc([x+4, y+4, x+s-4, y+s-4], -90, -90+_swp, fill=_col, width=11)
                if _i == 3:  # white indicator dot at the progress end
                    _ia = math.radians(-90 + 300)
                    _ix, _iy = _cx + (s/2-4) * math.cos(_ia), _cy + (s/2-4) * math.sin(_ia)
                    d.ellipse([_ix-6,_iy-6,_ix+6,_iy+6], fill=W)
            if _txt: _glyph_text(d, (_cx, _cy - (8 if _icon else 0)), _txt, 27, W, weight=700, stroke=1, stretch=0.85)
            if _i == 1: _center_text(d, (_cx, _cy + 20), "PM", _font(15), W)
            if _i == 4:  # min/max sit just below the weather bulb
                _center_text(d, (_cx - 19, y+s + 9), "16", _font(13), W); _center_text(d, (_cx + 19, y+s + 9), "34", _font(13), W)
            if _icon == "heart": _heart(d, _cx, y+s-24, 9, (255,90,90,255))
            elif _icon == "shoe": _shoe(d, _cx, y+s-24, _col)
            elif _icon == "drop":
                d.ellipse([_cx-5, y+s-30, _cx+5, y+s-20], fill=_col); d.polygon([(_cx-5,y+s-25),(_cx+5,y+s-25),(_cx,y+s-14)], fill=_col)
            elif _icon == "sun":
                d.ellipse([_cx-5, y+16, _cx+5, y+26], fill=(250,180,80,255))
            elif _icon == "runner":
                d.ellipse([_cx+3, _cy-20, _cx+16, _cy-7], fill=_col)
                for _j in [((1,-7),(-7,3)), ((1,-7),(11,0)), ((11,0),(16,-7)), ((1,-7),(-13,-1)), ((-7,3),(3,13)), ((3,13),(13,16)), ((-7,3),(-14,13)), ((-14,13),(-8,19))]:
                    d.line([_cx+_j[0][0], _cy+_j[0][1], _cx+_j[1][0], _cy+_j[1][1]], fill=_col, width=7)
    if slug == "active":
        # Stock-way bulbs (active20 Koru + widgets/complication.css,
        # measured from orig; PIL angles, gap at the bottom for the
        # provider icon): small icon bulbs are solid discs, medium/
        # large ranged bulbs carry track+progress arcs, bulb text and
        # icons are the muted flavour colour, not white.
        _pink = (255,126,156,255); _lav = (192,165,255,255); _mute = (168,103,124,255); _disc = (50,25,31,255)
        for _i, (x, y, s, *k) in enumerate(spec.get("slots", [])[:5]):
            _cx, _cy = x+s/2, y+s/2
            _bw = [11, 8, 11, 11, 8][_i]  # measured stock preview arc widths (480 face)
            _box = [x+1, y+1, x+s-1, y+s-1]
            if _i in (0, 3):
                d.ellipse([x, y, x+s, y+s], fill=_disc)
            else:
                d.ellipse([x, y, x+s, y+s], fill=(0,0,0,255))
            if _i == 0:
                # Full runner glyph (shared stock-pose runner, lavender).
                _runner(d, _cx, _cy, 52, _lav)
            elif _i == 1:
                d.arc(_box, 290, 360, fill=_disc, width=_bw); d.arc(_box, 0, 60, fill=_disc, width=_bw)
                d.arc(_box, 120, 280, fill=_pink, width=_bw)
                _center_text(d, (_cx,_cy-8), "5,275", _font(26, weight=700), _mute)
                from PIL import Image as _SImg, ImageDraw as _SDraw
                _st = _SImg.new("RGBA", (44, 30), (0,0,0,0)); _sd = _SDraw.Draw(_st); _shoe(_sd, 22, 14, _mute)
                _st = _st.rotate(-25, resample=_SImg.BICUBIC, expand=True); img.paste(_st, (int(_cx-_st.width/2), int(y+s-28-_st.height/2)), _st); d = ImageDraw.Draw(img); d._image = img
            elif _i == 2:
                d.arc(_box, 120, 360, fill=_pink, width=_bw); d.arc(_box, 0, 60, fill=_pink, width=_bw)
                _da = math.radians(230); _dx, _dy = _cx + (s/2-10) * math.cos(_da), _cy + (s/2-10) * math.sin(_da)
                d.ellipse([_dx-6,_dy-6,_dx+6,_dy+6], fill=_lav)
                _center_text(d, (_cx,_cy-6), "68", _font(30, weight=700), _mute); _heart(d, _cx, _cy+22, 12, _mute)
            elif _i == 3:
                _heart(d, _cx, _cy-2, 17, _lav)
            elif _i == 4:
                # Weather: mauve->light gradient arc W/N, white arc E,
                # indicator dot at NW (~312deg), min/max at the feet.
                for _seg in range(16):
                    _a0 = 140 + _seg * 10; _f = _seg / 15
                    _gc = tuple(int((165,100,120)[_c] + ((235,215,220)[_c] - (165,100,120)[_c]) * _f) for _c in range(3)) + (255,)
                    d.arc(_box, _a0, _a0 + 11, fill=_gc, width=_bw)
                d.arc(_box, 330, 360, fill=W, width=_bw); d.arc(_box, 0, 30, fill=W, width=_bw)
                _da = math.radians(312); _dx, _dy = _cx + (s/2-9) * math.cos(_da), _cy + (s/2-9) * math.sin(_da)
                d.ellipse([_dx-6,_dy-6,_dx+6,_dy+6], fill=_lav)
                _center_text(d, (_cx,_cy-8), "28°", _font(26, weight=700), _mute)
                _center_text(d, (_cx-42, _cy+40), "16", _font(13, weight=700), _mute); _center_text(d, (_cx+42, _cy+40), "34", _font(13, weight=700), _mute)
    if slug in ("analog", "analog_arcs"):
        # Preview mirrors the slot-owned bulbs: disc under every bulb,
        # sample progress ring on the ranged bulbs (analog hr,
        # analog_arcs hr/steps), perimeter tracks on the arc slots.
        for (x, y, s, *k) in spec.get("slots", []):
            if slug == "analog_arcs":
                # Stock bulbs sit on dark discs (orig sample (21,27,28)).
                d.ellipse([x, y, x + s, y + s], fill=(0,0,0,255))
                if k and k[0] in ("hr", "steps"):
                    d.arc([x+3, y+3, x+s-3, y+s-3], 30, 200, fill=C(spec.get("hh", "#FFFFFFFF")), width=5) if k[0] == "hr" else d.arc([x+3, y+3, x+s-3, y+s-3], 180, 285, fill=C(spec.get("hh", "#FFFFFFFF")), width=6)
                continue
            if (k and k[0] in ("hr", "steps")) or slug == "analog":
                # Stock bulb ring: full slot radius, ~9px @450, small
                # bottom gap behind the heart (orig profile).
                d.arc([x, y, x+s, y+s], 110, 70, fill=C(spec.get("hh", "#FFFFFFFF")), width=9)
        if slug == "analog_arcs":
            for _mid in (315, 45, 225, 135):
                d.arc([18,18,432,432], _mid - 28 - 90, _mid + 28 - 90, fill=(56,102,114,255), width=2)
            # Stock preview bulb contents (own glyphs, stock layout):
            # top heart icon, right THU/MAY 24 date, left 68+heart,
            # bottom 5,275+shoe.
            _heart(d, 225, 120, 16, (176,232,236,255)); d.line([219,112,232,128], fill=(0,0,0,255), width=3)
            _center_text(d, (315, 192), "THU", _font(24), W)
            _center_text(d, (315, 216), "MAY 24", _font(15), W)
            d.rounded_rectangle([306,164,324,180], radius=3, outline=(176,232,236,255), width=2); d.line([306,169,324,169], fill=(176,232,236,255), width=2)
            _center_text(d, (135, 218), "68", _font(28), W); _heart(d, 135, 248, 10, (176,232,236,255))
            _center_text(d, (225, 313), "5,275", _font(24), W); _shoe(d, 225, 340, (176,232,236,255))
    for i, (x, y, s, *k) in enumerate(spec.get("slots", [])):
        if slug in ("shapes", "rotation", "reveal", "active", "chronograph", "analog_arcs", "abstract", "ink", "colorform"): continue
        if slug == "pacific": continue  # stock preview bulbs are empty pill markers (jqv left/right bulbs, no sample text)
        if slug == "weave":
            pass  # side bulbs are gradient discs drawn in the weave branch below; no bottom bulb in the digital layout
        elif spec.get("bulb") and not (slug == "time_in_time" and k and k[0] in ("weather", "hr")): d.ellipse([x, y, x + s, y + s], fill=C(spec["bulb"][0] if isinstance(spec["bulb"], tuple) else spec["bulb"]))  # preview of the slot-owned bulb disc (TimeInTime weather/hr bulbs are ring-only on black in the stock preview)
        if slug == "modular":
            d.ellipse([x+6, y+6, x + s-6, y + s-6], fill=(38,40,46,255))
            _cx, _cy = x + s/2, y + s/2
            # Stock preview provider images, centred in the bulb:
            # Fit heart 40x35, Gemini sparkle 50x50, runner 38x39 (@480).
            if i == 0:
                _fit_heart(d, _cx, _cy, 38)
            elif i == 2:
                _runner(d, _cx, _cy, 37, (37,187,229,255), (172,227,239,255))
            else:
                _sparkle_gradient(d, _cx, _cy, 47, 47)
            continue
        if slug == "weave":
            if i == 2: continue  # bottom bulb belongs to the analog layout only
            from PIL import Image as _WImg
            _wg = _WImg.new("RGBA", (s, s), (0,0,0,0)); _wp = _wg.load()
            for _wy in range(s):
                for _wx in range(s):
                    _wr = (( _wx - s/2) ** 2 + (_wy - s/2) ** 2) ** 0.5 / (s/2)
                    if _wr <= 1:
                        _wt = _wr ** 3
                        _gr, _gg, _gb = 8 + 62 * _wt, 14 + 116 * _wt, 8 + 38 * _wt
                        # Stock bulbs carry the grey gradient overlays
                        # (tubes images/complication_gradient_top/bottom):
                        # the top rim reads desaturated grey-green, the
                        # bottom rim saturated green (measured on orig).
                        _top = max(0.0, (s/2 - _wy) / (s/2)) * _wr
                        _gr, _gg, _gb = (_gr + (59 - _gr) * _top * 0.55, _gg + (71 - _gg) * _top * 0.55, _gb + (54 - _gb) * _top * 0.55)
                        _wp[_wx, _wy] = (int(_gr), int(_gg), int(_gb), 255)
            img.paste(_wg, (x, y), _wg); d = ImageDraw.Draw(img); d._image = img
            _icx, _icy = x + s/2, y + s/2
            # Stock mono images 56x56 / 56x51 @480 in a 120 bulb, centred.
            if i == 0:
                _sparkle(d, _icx, _icy, 52, 52, W)
            else:
                _runner(d, _icx, _icy, 52, W)
            continue
        kind = k[0] if k else "generic"
        if kind in ("date", "date_slot"): continue
        if slug == "bold_utility" and kind == "generic": continue
        if slug == "bold_utility" and kind == "sec": d.ellipse([x, y, x + s, y + s], fill=(45,52,30,255))
        if slug == "adventure":
            d.ellipse([x, y, x + s, y + s], fill=(0,0,0,255))
            # Stock preview bulb arcs (angular white-pixel spans,
            # PIL deg): left bulb white 120->430 (SE gap), right bulb
            # white 120->280 only (right half is the dark track).
            if i == 0:
                d.arc([x+1, y+1, x+s-1, y+s-1], 120, 430, fill=(235,235,235,255), width=6)
                _da = math.radians(221); _dx2, _dy2 = x + s/2 + (s/2-4) * math.cos(_da), y + s/2 + (s/2-4) * math.sin(_da)
                d.ellipse([_dx2-6, _dy2-6, _dx2+6, _dy2+6], outline=(255,117,114,255), width=3)
            else:
                d.arc([x+1, y+1, x+s-1, y+s-1], 120, 280, fill=(235,235,235,255), width=6)
        elif slug in ("expedition", "bold_utility"):
            d.ellipse([x, y, x + s, y + s], fill=(55,60,24,255) if slug == "bold_utility" else (51,51,51,255))
        if slug == "expedition":
            d.ellipse([x, y, x + s, y + s], fill=(0,0,0,255))
            if i == 0:
                # Left bulb: sage arc top/right/bottom/west, rating dot
                # at SW on the arc, waves icon under the value.
                d.arc([x+3,y+3,x+s-3,y+s-3], -90, 170, fill=(205,218,205,255), width=5)
                _da = math.radians(140); _dx, _dy = x+s/2 + (s/2-6) * math.cos(_da), y+s/2 + (s/2-6) * math.sin(_da)
                d.ellipse([_dx-7,_dy-7,_dx+7,_dy+7], fill=(230,240,230,255)); d.ellipse([_dx-3,_dy-3,_dx+3,_dy+3], fill=(165,195,160,255))
                for _wy in (y+s-20, y+s-13):
                    _pts = [(x+s/2-13+_t*2, _wy + 1.5*math.sin(_t*1.05)) for _t in range(14)]
                    d.line(_pts, fill=(200,215,200,255), width=2)
            elif i == 1:
                # Right bulb: dark track all round, pale progress only
                # at the bottom, shoe under the value (stock colours).
                d.arc([x+3,y+3,x+s-3,y+s-3], 0, 360, fill=(32,38,32,255), width=6)
                d.arc([x+3,y+3,x+s-3,y+s-3], 80, 150, fill=(155,175,145,255), width=5)
                _shoe(d, x + s/2, y + s - 16, (155,175,145,255))
        if slug == "large_scale":
            # Orig preview ring: starts at the white dot (upper-left,
            # ~-124deg PIL) and sweeps ~275deg clockwise, width ~15.
            d.arc([x, y, x + s, y + s], -124, 151, fill=(128,253,213,255), width=15)
            d.ellipse([173,246,189,262], fill=(255,255,255,255))
            _heart(d, 225, 361, 21, (128,253,213,255))
        _txt = "36" if (slug == "bold_utility" and kind == "sec") else "10" if (slug == "expedition" and i == 0) else kind_sample.get(kind, "68")
        if slug == "large_scale":
            _glyph_text(d, (x + s/2, y + s/2 - 8), _txt, 44, W, weight=800, stroke=0)
        else:
            _center_text(d, (x + s/2, y + s/2 + (8 if slug == "adventure" else 16 if slug == "track" else -6 if slug == "expedition" else (1 if slug == "analog" else -8) if kind in ("hr", "comp_hr") else 0)), _txt, _font(32, weight=700) if slug == "time_in_time" else _font(52, weight=700) if (slug == "bold_utility" and kind == "sec") else _font(44 if (slug == "bold_utility" and kind == "sec") else 28 if s < 120 else 40), (255,117,114,255) if slug == "adventure" else (217,249,157,255) if (slug == "bold_utility" and kind == "sec") else (211,215,211,255) if slug == "expedition" else W)
        if slug == "adventure" and kind == "comp_hr": _heart(d, x + s/2, y + s - 18, 14, (255,117,114,255))
        elif slug == "adventure" and kind == "comp_steps": _shoe(d, x + s/2, y + s - 22, (255,117,114,255))
        elif slug == "track" and kind == "comp_steps":
            _scx, _scy = x + s/2, y + 26
            d.polygon([(_scx-14,_scy+7),(_scx-12,_scy+1),(_scx-5,_scy-3),(_scx+2,_scy-7),(_scx+7,_scy-11),(_scx+12,_scy-5),(_scx+14,_scy+3),(_scx+12,_scy+8),(_scx-7,_scy+10)], fill=(210,210,215,255))
            d.line([_scx-7,_scy+2,_scx+5,_scy-5], fill=(36,36,40,255), width=3)
            d.line([_scx-2,_scy+4,_scx+7,_scy-2], fill=(36,36,40,255), width=3)
        elif kind in ("hr", "comp_hr"):
            hx, hy = x + s/2, y + s/2 + (33 if slug == "analog" else 24)
            d.ellipse([hx-11, hy-6, hx, hy+5], fill=C(spec.get("hh", "#FFFFFFFF"))); d.ellipse([hx, hy-6, hx+11, hy+5], fill=C(spec.get("hh", "#FFFFFFFF")))
            d.polygon([(hx-11, hy), (hx+11, hy), (hx, hy+13)], fill=C(spec.get("hh", "#FFFFFFFF")))
    if slug == "shapes":
        d.ellipse([173,281,274,382], fill=C(spec["bulb"]))
        # Stock bulb sample: 13 dots in a diamond (rows 1/3/5/3/1,
        # spacing ~10px, dot d7) centred on the bulb.
        for _row, _n in enumerate((1, 3, 5, 3, 1)):
            for _k in range(_n):
                _dx, _dy = 224 + (_k - (_n - 1) / 2) * 9.5, 332 + (_row - 2) * 9.5
                d.ellipse([_dx-3,_dy-3,_dx+3,_dy+3], fill=(234,67,53,255))
    if slug == "colorform":
        from PIL import Image as _CF
        for (_px,_py,_dv,_rw) in [(36,103,1,0),(171,27,0,0),(146,248,0,1),(293,175,9,1)]:  # traced stock-preview tile origins (orig 456 -> 450), not the live stacked grid
            _dt = _CF.open(__import__("io").BytesIO(digit_bitmap(_dv, _rw)))
            img.paste(_dt, (_px,_py), _dt); d = ImageDraw.Draw(img); d._image = img
    for el in spec.get("digital", []):
        if slug == "colorform": continue
        if el[0] == "quad" and slug == "create":
            # Stock digits are furry tubes along the traced goo
            # centre-lines (GOO_PATHS, same table as colorform),
            # then fur fringe OUTSIDE the tube only and sparkles in it.
            import random as _cr
            from PIL import Image as _CImg, ImageDraw as _CDraw
            _rng = _cr.Random(42)
            for (cx, cy, txt, col) in [(178, 165, "0", (168,206,88,255)), (276, 164, "4", (242,175,135,255)), (176, 302, "2", (205,110,40,255)), (278, 302, "8", (208,186,74,255))]:
                _W2, _H2 = 158, 192
                _alpha = _goo_alpha(int(txt), _W2, _H2, tube_w=38, box=(0.30,0.28,0.70,0.72))
                _tile = _CImg.new("RGBA", (_W2, _H2), (0,0,0,0)); _gp = _tile.load()
                for _yy in range(_H2):
                    _f = _yy / max(_H2-1,1)
                    _gc = tuple(max(0,min(255,int(col[k] * (1.06 - 0.12 * _f)))) for k in range(3))
                    for _xx in range(_W2): _gp[_xx,_yy] = (*_gc, 255)
                if txt == "8":  # soft pink/teal fur blotches on the yellow tube
                    _pp = _tile.load()
                    for _yy in range(_H2):
                        for _xx in range(_W2):
                            _d1 = ((_xx-_W2*0.30)/(_W2*0.23))**2 + ((_yy-_H2*0.28)/(_H2*0.21))**2
                            _d2 = ((_xx-_W2*0.70)/(_W2*0.23))**2 + ((_yy-_H2*0.74)/(_H2*0.21))**2
                            if _d1 < 1.0: _pp[_xx,_yy] = (232,130,180,255)
                            elif _d2 < 1.0: _pp[_xx,_yy] = (110,200,175,255)
                _tile.putalpha(_alpha)
                # Dense soft fur halo (stock digits read as pom-pom
                # fuzz, not sparse hair): blurred, darkened alpha
                # underlay extending ~6px past the tube edge.
                from PIL import ImageFilter as _CF2
                _halo = _CImg.new("RGBA", (_W2, _H2), (int(col[0]*0.82), int(col[1]*0.82), int(col[2]*0.82), 255))
                _halo.putalpha(_alpha.filter(_CF2.GaussianBlur(4)).point(lambda a: int(a * 0.85)))
                img.paste(_halo, (int(cx - _W2/2), int(cy - _H2/2)), _halo); d = ImageDraw.Draw(img); d._image = img
                _td = _CDraw.Draw(_tile); _ap = _tile.load()
                for _ in range(500):  # short fur strands inside the tube ring
                    _fx, _fy = _rng.randint(5,_W2-6), _rng.randint(5,_H2-6)
                    if _ap[_fx,_fy][3] == 0: continue
                    _sc = tuple(max(0,min(255, int(c * _rng.choice((0.84, 1.14))))) for c in col[:3])
                    _td.line([_fx,_fy,_fx+_rng.randint(-3,3),_fy+_rng.randint(-3,3)], fill=_sc+(160,), width=2)
                for _ in range(7):  # small star gems inside the tube
                    _sx, _sy = _rng.randint(34,_W2-35), _rng.randint(34,_H2-35)
                    if _ap[_sx,_sy][3] == 0: continue
                    _td.polygon([(_sx,_sy-7),(_sx+2,_sy-2),(_sx+7,_sy),(_sx+2,_sy+2),(_sx,_sy+7),(_sx-2,_sy+2),(_sx-7,_sy),(_sx-2,_sy-2)], fill=(255,255,255,230))
                img.paste(_tile, (int(cx - _W2/2), int(cy - _H2/2)), _tile)
                d = ImageDraw.Draw(img); d._image = img
        elif el[0] == "quad":
            _, x, y, w, h, size, colors = el
            _last9 = "9" if slug == "digital_bold" else "8"
            _defquad = ["#FFFFCBC9", "#FFF99586", "#FFFDB78F", "#FFFFCAED"]
            if slug == "digital_bold":
                # Stock BoldDigitalTimeElement.e/h/a (192 grid x2.34375):
                # pairs centred on the bounds centre (225,225), baselines
                # centre+size*0.06625 (hours) and centre+size*0.68375
                # (minutes), each digit offset (wL+wR)/4 - size*0.12/2
                # from the pair centre, fill over a black stroke of
                # size*8/202 (interactive stroke t=8, izr JUST_TIME).
                _qf = _font(size)
                for _pi, (_l, _r, _base) in enumerate([("1", "0", 225 + size * 0.06625), ("0", _last9, 225 + size * 0.68375)]):
                    _off = (_qf.getlength(_l) + _qf.getlength(_r)) / 4 - size * 0.06
                    for _txt, _cx, _col in [(_l, 225 - _off, colors[_pi * 2]), (_r, 225 + _off, colors[_pi * 2 + 1])]:
                        d.text((_cx, _base), _txt, font=_qf, fill=C(_col) if _col.startswith("#") else C(_defquad[_pi * 2 + (0 if _txt == _l else 1)]), stroke_width=9, stroke_fill=(0, 0, 0, 255), anchor="ms")
            else:
                for _qi, (dx, dy, txt, col) in enumerate([(x, y, "1", colors[0]), (x + w/2, y, "0", colors[1]), (x, y + h/2, "0", colors[2]), (x + w/2, y + h/2, _last9, colors[3])]):
                    _center_text(d, (dx + w/4, dy + h/4), txt, _font(size), C(col) if col.startswith("#") else C(_defquad[_qi]))
        else:
            fmt, x, y, w, h, size, color = el[:7]
            text = {"hh": "10", "mm": "09", "hh:mm": "10:09 AM" if slug == "chronograph" else "10:09", "hh:mm:ss": "10:09:36 AM" if slug == "curry" else "10:09:36"}[fmt]
            if slug == "weave":
                # Tabular per-digit cells, mirroring tab_digit_row():
                # cell centres at pair centre -38/+38, ink centre -4.
                from PIL import Image as _WImg2
                _wf = _font(size)
                for _ci, _ch in enumerate(text):
                    _wt = _WImg2.new("RGBA", (240, 240), (0,0,0,0)); _wd = ImageDraw.Draw(_wt)
                    _wd.text((120, 120), _ch, font=_wf, fill=(210,252,0,255), anchor="mm")
                    _wcx = x + w/2 + (-38 if _ci == 0 else 38); _wcy = y + h/2 - 4
                    img.paste(_wt, (int(_wcx - 120), int(_wcy - 120)), _wt)
                d = ImageDraw.Draw(img); d._image = img
            elif slug == "bold_utility":
                # Tabular per-digit cells, mirroring bold_digit_row():
                # advance-centred (anchor mm, not ink bbox, so '1' keeps
                # its stacked left offset), pair centre -2, ink centre -6.
                from PIL import Image as _BImg
                _bf = _font(size, weight=800)
                for _ci, _ch in enumerate(text):
                    _bt = _BImg.new("RGBA", (240, 240), (0,0,0,0)); _bd = ImageDraw.Draw(_bt)
                    _bd.text((120, 120), _ch, font=_bf, fill=C(color), anchor="mm")
                    _bcx = x + w/2 - 2 + (-45 if _ci == 0 else 45); _bcy = y + h/2 - (1 if fmt == "hh" else 4)
                    img.paste(_bt, (int(_bcx - 120), int(_bcy - 120)), _bt)
                d = ImageDraw.Draw(img); d._image = img
            elif slug == "weave":
                from PIL import Image as _VImg
                _vt = _VImg.new("RGBA", (300, 220), (0,0,0,0)); _vd = ImageDraw.Draw(_vt)
                _center_text(_vd, (150, 110), text, _font(size), (210,252,0,255))
                img.paste(_vt, (int(x + w/2 - 150), int(y + h/2 - 114)), _vt); d = ImageDraw.Draw(img); d._image = img  # stock preview glyph tops sit 4px above the box centre (measured bbox)
            elif slug in ("school", "bedtime", "downtime"):
                # Per-face stock Clock font (Koru main.css): bedtime
                # GoogleSansFlex-800_W110_R100 @120 (<=450) opacity .9,
                # downtime 500_RW100 @140 opacity .8, school
                # 1000_W110_R100 @140 opacity 1 (480 scaler -> 450 size
                # in SPEC). The wdth/weight live in the face instance
                # (FACE_FONT_INSTANCES); no synthetic stretch.
                _ma = {"bedtime": 230, "downtime": 240, "school": 255}[slug]
                _mc = _defcol if _flav else C(color)
                _glyph_text(d, (x + w/2, y + h/2), text, size, (_mc[0], _mc[1], _mc[2], _ma), stroke=0, stretch=1.0)
            elif slug == "adventure":
                _glyph_text(d, (x + w/2, y + h/2), text, size, (255,117,114,255), stroke=0, stretch=0.92)
                _cf = _font(size); _cw = _cf.getlength(text) * 0.92; _cx0 = x + w/2 - _cw/2; _cy0 = y + h/2
                for _pref in ("1", "10:"):
                    _zx = _cx0 + _cf.getlength(_pref) * 0.92 + _cf.getlength("0") * 0.46
                    d.line([_zx+10, _cy0-22, _zx-10, _cy0+22], fill=(255,117,114,255), width=7)
            elif slug == "concentric":
                _glyph_text(d, (x + w/2, y + h/2), text, size, C(color), stroke=0, stretch=1.0)
            elif slug == "large_scale":
                # Stock Accessible digits sit at measured ink centres
                # (61,149,219,287,376; ink centre y154 at 450): the
                # single centred string put the hour pair ~8px left.
                for _ch, _cx in zip("10:09", (61,149,219,287,376)):
                    _glyph_text(d, (_cx, 154), _ch, 118 if _ch == ":" else size, C(color), stroke=0, stretch=1.0)  # colon dots measure 21px wide vs 26 for the digit font's colon at size150
            elif slug == "vista":
                # Artist stock digits are bitmap digits at measured
                # ink centres (135,173,203,234,278; centre y109) on
                # the stock preview; the centred string put the pair
                # ~8px left once the digits reached full size.
                for _ch, _cx in zip("10:09", (137,175,205,236,280)):
                    _glyph_text(d, (_cx, 109), _ch, size, W, stroke=0, stretch=1.0)
            elif slug == "reveal":
                # Reveal Clock is GoogleSansFlex-450 (reveal/main.css).
                _glyph_text(d, (x + w/2, y + h/2), text, size, W, stroke=0, stretch=1.0)
            else:
                _tc = (157,168,178,255) if slug == "corsa" else C(color) if color.startswith("#") else _defcol if _flav else (255,117,114,255)
                if slug == "track":
                    for _di, _ch in enumerate(text):
                        _glyph_text(d, (x + w * (_di + 0.5) / len(text), y + h/2), _ch, size, _tc, stroke=0, stretch=1.0)
                else:
                    _center_text(d, (x + w/2 - (17 if slug == "expedition" else 0), y + h/2), text, _font(size, weight=550) if slug == "modular" else _font(size, weight=800) if slug == "bold_utility" else _font(size, weight=800) if slug == "corsa" else _font(size, weight=750) if slug in ("active", "expedition") else _font(size), _tc, stroke=0 if slug in ("bold_utility", "active", "expedition") else 1 if slug == "adventure" else 0)
    if slug == "track":
        # Preview sample of track_arc_slot(): track sweep plus a
        # 62% progress sweep and its end indicator (PIL angles are
        # WFF angles - 90).
        d.arc([0,0,450,450], -76.7, 256.7, fill=(38,38,40,255), width=22)
        d.arc([0,0,450,450], -76.7, 100.0, fill=(189,189,197,255), width=22)
        _ta = math.radians(190)  # stock indicator sits ~190deg from top (just past bottom)
        _tx, _ty = 225 + 214 * math.sin(_ta), 225 - 214 * math.cos(_ta)
        d.ellipse([_tx-8.5,_ty-8.5,_tx+8.5,_ty+8.5], fill=(0,0,0,255))
        d.ellipse([_tx-4,_ty-4,_tx+4,_ty+4], fill=(255,255,255,255))
    if spec.get("prime"):
        # Stock WordClock lines (jtn/jtm): hour LEFT, tens LEFT, unit
        # RIGHT around the bounds (40,183,370x94), size 75; preview
        # positions match the live PartText rows at y100/185/269.
        # Word widths from orig ink: Ten 121px, Nine 146px @450
        # (Flex Bold runs ~7%/3% wide); condense the preview tiles.
        _glyph_text(d, (102, 144), "Ten", 75, C("#FFF8908B"), weight=700, stroke=0, stretch=0.94)
        d.text((40, 182), "Oh", font=_font(75), fill=W)
        _glyph_text(d, (329, 312), "Nine", 75, W, weight=700, stroke=0, stretch=0.97)
    if slug == "adventure":
        _center_text(d, (225, 95), "AM", _font(15), (24,24,28,255))
        _sc=(255,117,114,255)
        d.ellipse([326,73,340,87], fill=_sc)  # sun by UV label
        for _sa in range(0,360,45):
            _sr=math.radians(_sa); d.line([333+10*math.cos(_sr),80+10*math.sin(_sr),333+13*math.cos(_sr),80+13*math.sin(_sr)], fill=_sc, width=2)
        d.arc([54,130,76,152], 300, 80, fill=_sc, width=3)  # crescent by sunset label
        d.polygon([(180,378),(186,388),(180,396),(174,388)], fill=_sc)  # flame by steps label (stock sits right of the 1,500 text end, C25)
        d.ellipse([316,364,334,382], fill=_sc)  # battery dot below-left of FULL label, not on the text (C25)
        for txt, mid, flip in [("6:32PM", 315, False), ("UV 3", 45, False), ("1,500", 225, True), ("FULL", 135, True)]:
            _arc_text(d, txt, 183, mid, 19, (255,117,114,255), flip=flip)
    if slug == "colorform":
        # Stock editor preview: weekday + day-of-month tilted at the
        # top-left over the hour digits, white sparkles in the gaps.
        from PIL import Image as _DImg
        _dtile = _DImg.new("RGBA", (190, 60), (0,0,0,0)); _dd = ImageDraw.Draw(_dtile)
        for _li, (_ch, _lc) in enumerate(zip("THU", [(242,153,74,255),(168,224,99,255),(126,211,232,255)])):
            _dd.text((4 + _li * 26, 14), _ch, font=_font(30, weight=800), fill=_lc)
        _dd.rounded_rectangle([88, 10, 138, 46], radius=16, fill=(37,37,61,255))
        _center_text(_dd, (113, 28), "24", _font(24, weight=800), (174,146,236,255))
        _dtile = _dtile.rotate(28, resample=_DImg.BICUBIC, expand=True)
        img.paste(_dtile, (-6, -22), _dtile)  # traced THU/24 position (stock pill bbox 122-174,15-57 at 450); d = ImageDraw.Draw(img); d._image = img
        # Traced goo drops (stock preview ink outlines, global 450
        # coords, rainbow gradient by global y + traced gloss), 3x SS.
        from PIL import Image as _DrImg, ImageDraw as _DrDraw
        _SS = 3
        _ov = _DrImg.new("RGBA", (450*_SS, 450*_SS), (0,0,0,0)); _od = _DrDraw.Draw(_ov)
        for _poly, _glosses in CF_DROPS_TRACED:
            _pts = [(x*_SS, y*_SS) for x, y in _smooth_poly(_poly)]
            _od.polygon(_pts, fill=(255,255,255,255))
        _mask = _ov.split()[3]
        _gradimg = _DrImg.new("RGBA", (450*_SS, 450*_SS), (0,0,0,0)); _gp = _gradimg.load()
        for _yy in range(450*_SS):
            _t = _yy / (450*_SS - 1)
            _c = None
            for _si in range(len(CF_STOPS)-1):
                if CF_STOPS[_si][0] <= _t <= CF_STOPS[_si+1][0]:
                    _f = (_t-CF_STOPS[_si][0])/(CF_STOPS[_si+1][0]-CF_STOPS[_si][0]); _c0,_c1 = CF_STOPS[_si][1],CF_STOPS[_si+1][1]
                    _c = tuple(int(_c0[_k]+(_c1[_k]-_c0[_k])*_f) for _k in range(3)); break
            if _c is None: _c = CF_STOPS[-1][1]
            for _xx in range(450*_SS): _gp[_xx,_yy] = (*_c,255)
        _gradimg.putalpha(_mask)
        _od2 = _DrDraw.Draw(_gradimg)
        for _poly, _glosses in CF_DROPS_TRACED:
            for _g in _glosses:
                _od2.polygon([(x*_SS, y*_SS) for x, y in _smooth_poly(_g)], fill=(255,255,255,235))
        _gradimg = _gradimg.resize((450,450), _DrImg.LANCZOS)
        img.paste(_gradimg, (0,0), _gradimg); d = ImageDraw.Draw(img); d._image = img
        for (_sx, _sy, _sr) in [(188, 64, 13), (162, 244, 12), (387, 314, 13)]:
            d.polygon([(_sx,_sy-_sr),(_sx+3,_sy-3),(_sx+_sr,_sy),(_sx+3,_sy+3),(_sx,_sy+_sr),(_sx-3,_sy+3),(_sx-_sr,_sy),(_sx-3,_sy-3)], fill=(255,255,255,235))
    if slug == "rotation":
        # Index disc at preview time (36s -> index 7 at 210 degrees,
        # r186, d70, colour-b) under the hands; the number stays
        # upright. Live equivalent is rotation_index_disc().
        _ia = math.radians(210 - 90); _ix, _iy = 225 + 186 * math.cos(_ia), 225 + 186 * math.sin(_ia)
        d.ellipse([_ix-35,_iy-35,_ix+35,_iy+35], fill=(50,58,255,255))
        _center_text(d, (_ix, _iy), "7", _font(50), (0,0,0,255))
    if spec["mode"] in ("analog", "hybrid"):
        rx, ry, rw, rh = spec.get("analog_rect", (0, 0, 450, 450))
        pcx, pcy = rx + rw // 2, ry + rh // 2
        def _draw_hand(deg, length, width, fill, outline=False):
            if outline:
                # Rounded capsule outline (stock hour-hand-outline:
                # stroke with round caps at both ends), not a rectangle.
                a = __import__("math").radians(deg - 90)
                ux, uy = __import__("math").cos(a), __import__("math").sin(a); px, py = -uy, ux; hw2 = width / 2 - spec.get("outline_wt", 3) / 2
                _b = (pcx - 12*ux, pcy - 12*uy); _t = (pcx + (length - width / 2)*ux, pcy + (length - width / 2)*uy)
                d.line([(_b[0] + hw2*px, _b[1] + hw2*py), (_t[0] + hw2*px, _t[1] + hw2*py)], fill=fill, width=spec.get("outline_wt", 3))
                d.line([(_b[0] - hw2*px, _b[1] - hw2*py), (_t[0] - hw2*px, _t[1] - hw2*py)], fill=fill, width=spec.get("outline_wt", 3))
                _ad = deg - 90
                d.arc([_t[0]-hw2, _t[1]-hw2, _t[0]+hw2, _t[1]+hw2], _ad-90, _ad+90, fill=fill, width=spec.get("outline_wt", 3))
                d.arc([_b[0]-hw2, _b[1]-hw2, _b[0]+hw2, _b[1]+hw2], _ad+90, _ad+270, fill=fill, width=spec.get("outline_wt", 3))
            else:
                _hand(d, pcx, pcy, deg, length, width, fill)
        if slug in HAND_SHADOW:
            # Preview shadow layer (stock Jan analog_hand_shadow_* /
            # Koru hand_*_shadow.png, see HAND_SHADOW): the same
            # hands in black on their own layer, Gaussian-blurred and
            # pasted under the real hands.
            from PIL import Image as _ShI, ImageFilter as _ShF
            _sa, _sb, _sdx, _sdy = HAND_SHADOW[slug]
            _shimg = _ShI.new("RGBA", (450, 450), (0, 0, 0, 0)); _shd = ImageDraw.Draw(_shimg)
            if slug == "abstract":
                for deg, length, gap, width in [(305, spec["hour_len"], spec["hour_gap"], spec["hw"]), (58, spec["min_len"], spec["min_gap"], spec["mw"])]:
                    _a2 = math.radians(deg - 90); _ux2, _uy2 = math.cos(_a2), math.sin(_a2)
                    _sx2, _sy2 = pcx + _sdx + gap * _ux2, pcy + _sdy + gap * _uy2
                    _ex2, _ey2 = pcx + _sdx + length * _ux2, pcy + _sdy + length * _uy2
                    _shd.line([_sx2, _sy2, _ex2, _ey2], fill=(0, 0, 0, _sa), width=width)
                    _shd.ellipse([_ex2-width/2, _ey2-width/2, _ex2+width/2, _ey2+width/2], fill=(0, 0, 0, _sa))
            else:
                if not spec.get("hide_hour"):
                    _hand(_shd, pcx + _sdx, pcy + _sdy, 304.8, spec.get("hour_len", 165), spec.get("hw", 22), (0, 0, 0, _sa))
                _hand(_shd, pcx + _sdx, pcy + _sdy, 57.6, spec.get("min_len", 195), spec.get("mw", 12), (0, 0, 0, _sa))
                if spec.get("sec_style") == "dot":
                    _a2 = math.radians(216 - 90); _r2 = spec.get("sw", 26) // 2
                    _dx2, _dy2 = pcx + _sdx + spec.get("sec_len", 205) * math.cos(_a2), pcy + _sdy + spec.get("sec_len", 205) * math.sin(_a2)
                    _shd.ellipse([_dx2 - _r2, _dy2 - _r2, _dx2 + _r2, _dy2 + _r2], fill=(0, 0, 0, int(_sa * 0.85)))
                elif not spec.get("no_second"):
                    _hand(_shd, pcx + _sdx, pcy + _sdy, 216, spec.get("sec_len", 205), spec.get("sw", 5), (0, 0, 0, int(_sa * 0.85)))
            _shimg = _shimg.filter(_ShF.GaussianBlur(_sb))
            img.paste(_shimg, (0, 0), _shimg); d = ImageDraw.Draw(img); d._image = img
        if slug == "abstract":
            for deg, length, gap, width, col in [(305, spec["hour_len"], spec["hour_gap"], spec["hw"], spec["hh"]), (58, spec["min_len"], spec["min_gap"], spec["mw"], spec["mh"])]:
                a = __import__("math").radians(deg - 90)
                ux, uy = __import__("math").cos(a), __import__("math").sin(a)
                sx, sy = pcx + gap * ux, pcy + gap * uy
                ex, ey = pcx + length * ux, pcy + length * uy
                d.line([sx, sy, ex, ey], fill=C(col), width=width)
                d.ellipse([ex-width/2, ey-width/2, ex+width/2, ey+width/2], fill=C(col))
                d.ellipse([sx-width/2, sy-width/2, sx+width/2, sy+width/2], fill=C(col))
            # Hour tail past centre (orig ink to r25 SE of centre).
            _ta = __import__("math").radians(305 - 90)
            _tux, _tuy = __import__("math").cos(_ta), __import__("math").sin(_ta)
            _tl = max(4, spec.get("hour_tail", 25) - spec["hw"] // 2)
            _tx, _ty = pcx - _tl * _tux, pcy - _tl * _tuy
            d.line([pcx, pcy, _tx, _ty], fill=C(spec["hh"]), width=spec["hw"])
            d.ellipse([_tx-spec["hw"]/2, _ty-spec["hw"]/2, _tx+spec["hw"]/2, _ty+spec["hw"]/2], fill=C(spec["hh"]))
        else:
            # Curry stock preview hands read near-white (its colourway
            # color-a); the theme-fallback blue-grey is the live tint.
            if spec.get("hand_shadow"):
                for _deg, _len, _w in [(304.8, spec.get("hour_len", 165), spec.get("hw", 22)), (57.6, spec.get("min_len", 195), spec.get("mw", 12))]:
                    _hand(d, pcx + 3, pcy + 4, _deg, _len, _w, (0, 0, 0, 110))
            _hhc = (238,240,244,255) if slug == "curry" else C(spec["hh"])
            _mhc = (238,240,244,255) if slug == "curry" else C(spec["mh"])
            if not spec.get("hide_hour"):
                _draw_hand(304.8, spec.get("hour_len", 165), spec.get("hw", 22), _hhc, spec.get("outline_h", False))
            if slug != "corsa":  # corsa minute tube is drawn in its own block below
                _draw_hand(57.6, spec.get("min_len", 195), spec.get("mw", 12), _mhc, spec.get("outline_m", False))
        if spec.get("sec_style") == "dot":
            a = __import__("math").radians(216 - 90)
            dx, dy = pcx + spec.get("sec_len", 205) * __import__("math").cos(a), pcy + spec.get("sec_len", 205) * __import__("math").sin(a)
            r = spec.get("sw", 26) // 2
            d.ellipse([dx - r, dy - r, dx + r, dy + r], fill=C(spec["sh"]))
        elif not spec.get("no_second"):
            _draw_hand(216, spec.get("sec_len", 205), spec.get("sw", 5), C(spec["sh"]))
        if slug == "rotation":
            from PIL import Image as _Im, ImageDraw as _ID
            # Hand-carried text lies ON the hand axis, reading outward
            # (orig: MAY 24 centred at 55% of the hour hand, THURSDAY
            # at 62% of the minute hand, glyphs ~19px @450). A tile
            # rotated by (90-deg) aligns horizontal text with the hand.
            for txt, deg, length, col, frac, fsz in [("MAY 24", 304.8, spec.get("hour_len", 136), (20,20,30,255), 0.42, 17), ("THURSDAY", 57.6, spec.get("min_len", 190), (255,255,255,255), 0.62, 23)]:
                tile = _Im.new("RGBA", (280, 48), (0,0,0,0)); td = _ID.Draw(tile)
                _center_text(td, (140, 24), txt, _font(fsz), col)
                tile = tile.rotate(90 - deg, resample=_Im.BICUBIC, expand=True)
                a = __import__("math").radians(deg - 90)
                tx, ty = pcx + length*frac*__import__("math").cos(a), pcy + length*frac*__import__("math").sin(a)
                d._image.paste(tile, (int(tx - tile.width/2), int(ty - tile.height/2)), tile)
            # Second-hand tail (jrz case2, opposite the second hand)
            # and centre circles (jrz case3/5: salmon d38, black d14).
            # Second tail (live sectail 19x52) lies ON the minute
            # hand at preview time: salmon tip reads NE of centre.
            _ta = math.radians(36 - 90)
            d.line([pcx, pcy, pcx + 50 * math.cos(_ta), pcy + 50 * math.sin(_ta)], fill=(253,114,114,255), width=19)
            d.ellipse([pcx-19,pcy-19,pcx+19,pcy+19], fill=(253,114,114,255))
            d.ellipse([pcx-7,pcy-7,pcx+7,pcy+7], fill=(0,0,0,255))
        cd = spec.get("center", 16)
        if cd:
            cc = C(spec.get("center_color", spec["sh"]))
            d.ellipse([pcx-cd/2, pcy-cd/2, pcx+cd/2, pcy+cd/2], fill=cc)
            if slug == "rotation":
                ir = cd * 0.45
                d.ellipse([pcx-ir/2, pcy-ir/2, pcx+ir/2, pcy+ir/2], fill=(0,0,0,255))
            if spec.get("center_hollow"):
                ir = cd * 0.55
                d.ellipse([pcx-ir/2, pcy-ir/2, pcx+ir/2, pcy+ir/2], fill=(0,0,0,255))
            if spec.get("center_dot"):
                _dd = spec.get("center_dot_d", 20)
                d.ellipse([pcx-_dd/2, pcy-_dd/2, pcx+_dd/2, pcy+_dd/2], fill=C(spec["center_dot"]))
    if slug in ("pilot_bold", "analog_bold", "pilot"):
        _dc = {"pilot": (373, 226), "pilot_bold": (373, 226), "analog_bold": (369, 227)}[slug]
        # Stock date typefaces: analog_bold StandardDateElement
        # google_sans_flex wght858 (ixk case2 jat p=858), pilot_bold
        # wght500 (jrp case0).
        _dw, _ds = (858, 0.8) if slug == "analog_bold" else (500, 1.0)
        _glyph_text(d, _dc, "24", 32, (250,187,255,255) if slug == "analog_bold" else W, weight=_dw, stroke=0, stretch=_ds)
    if slug == "time_in_time":
        # Orig bulb rings are side arcs (gaps at top/bottom where the
        # indicator dot and the provider glyph sit), r50 w9 @450.
        for _bx, _by in [(258,47),(258,302)]:
            d.arc([_bx,_by,_bx+101,_by+101], -15, 60, fill=(244,143,177,255), width=9)
            d.arc([_bx,_by,_bx+101,_by+101], 120, 195, fill=(244,143,177,255), width=9)
        _glyph_text(d, (353, 223), "MAY", 28, W, weight=800, stroke=0)
        _glyph_text(d, (353, 250), "24", 22, W, weight=700, stroke=0)
        d.rounded_rectangle([348,177,370,203], radius=3, outline=W, width=2)
        d.line([348,183,370,183], fill=W, width=2)
        # Stock bulb glyphs: cloud under the weather value, heart under
        # the heart-rate value, and a white dot at each ring's end.
        for _bx, _by, _clk in [(308,97,308),(308,353,305)]:
            _a = math.radians(_clk - 90); _dx, _dy = _bx + 50*math.cos(_a), _by + 50*math.sin(_a)
            d.ellipse([_dx-6,_dy-6,_dx+6,_dy+6], fill=W)
        # Bulb glyphs read pale pink in the stock preview (cloud
        # core (251,200,235), heart (224,178,208)), not saturated.
        d.ellipse([295,123,311,134], fill=(247,186,216,255)); d.ellipse([305,120,323,132], fill=(247,186,216,255))
        d.rectangle([295,128,323,135], fill=(247,186,216,255))
        _heart(d, 308, 383, 10, (247,186,216,255))
    if slug == "analog_arcs":
        for txt, mid in [("6:32PM", 315), ("UV 3", 45), ("500", 225), ("28°", 135)]:
            _arc_text(d, txt, 212, mid, 17, (195,225,230,255), flip=mid in (135, 225, 180))
    if slug == "analog":
        _sx, _sy, _ss = spec["slots"][0][:3]
        _a = math.radians(320 - 90)
        d.ellipse([_sx + _ss/2 + _ss//2*math.cos(_a) - 6, _sy + _ss/2 + _ss//2*math.sin(_a) - 6, _sx + _ss/2 + _ss//2*math.cos(_a) + 6, _sy + _ss/2 + _ss//2*math.sin(_a) + 6], fill=W)
    if slug == "field":
        # Stock preview date: plain centred "THU 24" (no pill), cap
        # height 22px @450 -> font 30, stock lavender #D1ABE3.
        _center_text(d, (225, 316), "THU 24", _font(30, weight=900), (209,171,227,255))
    if slug == "adventure":
        _center_text(d, (88, 225), "THU", _font(19), W)
        _center_text(d, (351, 225), "MAY 24", _font(19), W)
        _center_text(d, (215, 225), "DIGITAL MODE", _font(19), W)
    if slug == "expedition":
        # Curved complication-8 preview: narrow pill high in the
        # seconds ring with a globe glyph (stock centre ~199,77).
        d.rounded_rectangle([155,64,265,96], radius=16, fill=(51,57,51,255))
        d.ellipse([163,71,181,89], outline=(185,200,185,255), width=2); d.ellipse([168,71,176,89], outline=(185,200,185,255), width=1); d.line([163,80,181,80], fill=(185,200,185,255), width=1)
        _center_text(d, (222, 80), "10:10AM", _font(19), (185,200,185,255))
        _center_text(d, (312, 175), "AM", _font(16), (211,215,211,255))
        _center_text(d, (139, 224), "PDT-AM", _font(22), (211,215,211,255))
        _center_text(d, (225, 224), "THU", _font(22), (211,215,211,255))
        _center_text(d, (311, 224), "MAY 24", _font(22), (211,215,211,255))
    if slug == "expedition":
        # Second dot only (digital styles have no analog hands).
        _sa = math.radians(216 - 90); _sx2, _sy2 = 225 + 150 * math.cos(_sa), 225 + 150 * math.sin(_sa)
        d.ellipse([_sx2-10,_sy2-10,_sx2+10,_sy2+10], fill=(95,110,95,255)); d.ellipse([_sx2-5,_sy2-5,_sx2+5,_sy2+5], fill=(230,240,230,255))
    if slug == "chronograph":
        # Stock hands are frames with an inner cut-out slot (HourHand
        # path inner rect 8 wide from y28, MinuteHand 4 wide from y26
        # @480 -> @450): repaint the slot in dial colour over the
        # solid preview hands.
        for _deg, _l0, _l1, _sw, _sf in [(304.8, 24, 108, 7, (155,167,155,255)), (57.6, 23, 148, 4, (116,124,112,255))]:
            _ha = math.radians(_deg - 90); _ux, _uy = math.cos(_ha), math.sin(_ha)
            d.line([225 + _l0 * _ux, 225 + _l0 * _uy, 225 + _l1 * _ux, 225 + _l1 * _uy], fill=_sf, width=_sw)
        _center_text(d, (225, 106), "MAY 24", _font(23), (72,82,66,255))
        _cloud(d, 223, 172, 22, (78,87,73,255))  # linear weather icon, left of the temperature
        _center_text(d, (246, 172), "28°", _font(20), (72,82,66,255))
        for (cx, cy, deg) in [(124, 225, 0), (326, 225, 0), (225, 326, 216)]:
            a = math.radians(deg - 90)
            d.line([cx, cy, cx + 52 * math.cos(a), cy + 52 * math.sin(a)], fill=(200, 230, 80, 255), width=4)
    if slug == "arts_culture":
        _center_text(d, (62, 190), "MAY", _font(24), (191,232,245,255))
        _center_text(d, (62, 222), "24", _font(24), (191,232,245,255))
        _center_text(d, (388, 280), "THU", _font(24), (200,232,138,255))
        from PIL import Image as _AI
        for _txt, _cx, _cy, _ang, _col in [("1",309,41,-24,(205,232,160,255)),("0",350,79,-12,(200,235,168,255)),("0",392,108,16,(168,220,216,255)),("9",408,178,36,(159,212,232,255))]:
            _t = _AI.new("RGBA", (70,80), (0,0,0,0)); _td = ImageDraw.Draw(_t)
            _center_text(_td, (35,40), _txt, _font(51, weight=1000), _col)  # artsandculture textArc font52@456->51@450
            _t = _t.rotate(-_ang, resample=_AI.BICUBIC, expand=True)
            d._image.paste(_t, (int(_cx-_t.width/2), int(_cy-_t.height/2)), _t)
    if slug == "create":
        pass  # stock centre style shows only the four big digits + diamond
    if slug == "corsa":
        from PIL import Image as _CI
        _hd = _CI.open(__import__("io").BytesIO(hour_disc_png())).rotate(0, resample=_CI.BICUBIC, center=(61,61))
        img.paste(_hd, (84,228), _hd); d = ImageDraw.Draw(img); d._image = img
        for _sv in range(0, 60, 2):  # stock preview bezel numerals stay upright as they travel
            _sa = math.radians(282 - _sv * 6)
            _center_text(d, (225 + 214 * math.sin(_sa), 225 - 214 * math.cos(_sa)), f"{_sv:02d}", _font(19), (122,131,141,255))
        # Right bulb dashed tick ring (live bulb arc texture).
        for _m in range(24):
            _a = math.radians(_m * 15 - 90)
            d.line([328 + 44 * math.cos(_a), 260 + 44 * math.sin(_a), 328 + 49 * math.cos(_a), 260 + 49 * math.sin(_a)], fill=(125,130,145,255), width=2)
        d.ellipse([324,206,332,214], fill=(196,181,235,255))
        d.rounded_rectangle([218,318,282,374], radius=24, fill=(52,48,70,255))
        d.rounded_rectangle([392,204,448,245], radius=20, fill=(0,0,0,255), outline=(182,215,252,255), width=2)
        # Minute hand: stock tube = thick lavender outline, black core,
        # rounded ends; centre pin is a small grey ring.
        _ma = math.radians(57.6 - 90); _mux, _muy = math.cos(_ma), math.sin(_ma)
        _tx0, _ty0 = 225 - 12*_mux, 225 - 12*_muy; _tx1, _ty1 = 225 + 146*_mux, 225 + 146*_muy
        d.line([_tx0, _ty0, _tx1, _ty1], fill=(178,198,240,255), width=21)
        d.ellipse([_tx0-10,_ty0-10,_tx0+10,_ty0+10], fill=(178,198,240,255)); d.ellipse([_tx1-10,_ty1-10,_tx1+10,_ty1+10], fill=(178,198,240,255))
        d.line([_tx0, _ty0, _tx1, _ty1], fill=(10,10,14,255), width=8)
        d.ellipse([_tx0-4,_ty0-4,_tx0+4,_ty0+4], fill=(10,10,14,255)); d.ellipse([_tx1-4,_ty1-4,_tx1+4,_ty1+4], fill=(10,10,14,255))
        d.ellipse([216,216,234,234], outline=(150,160,175,255), width=3); d.ellipse([221,221,229,229], fill=(0,0,0,255))
        d.line([112,276,100,292], fill=(196,181,235,255), width=10)  # hours-ring capsule marker at the disc rim
        d.line([112,276,100,292], fill=(20,20,24,255), width=4)
        _center_text(d, (145, 289), "10", _font(32), (182,215,252,255))
        _center_text(d, (420, 224), "36", _font(26), (182,215,252,255))
        _center_text(d, (249, 300), "THU", _font(26), (182,215,252,255))
        _center_text(d, (249, 349), "24", _font(36), (110,134,156,255))
        _heart(d, 328, 298, 13, (196,181,235,255))  # comp-w-icon: 24% of the 101 bulb, below the value
        # top bulb: sparkle glyph only (stock preview), no value text;
        # mono image 48x47 @480 centred in the bulb.
        d.ellipse([191,67,292,168], fill=(14,17,22,255), outline=(150,170,195,255), width=2)
        _sparkle(d, 241, 117, 45, 44, (196,181,235,255))
    if slug == "curry":
        _center_text(d, (225, 115), "05-24", _font(26), (240,121,90,255))
        _center_text(d, (225, 169), "28°", _font(20), (240,121,90,255))
        for _txt, _cdeg in [("500",262),("65",38),("5,275",128),("68",202)]:
            _arc_text(d, _txt, 194, _cdeg, 19, (240,121,90,255), flip=_cdeg > 90)
        _wa = math.radians(228 - 90)  # white indicator dot on the SW arc
        _wx, _wy = 225 + 218 * math.cos(_wa), 225 + 218 * math.sin(_wa)
        d.ellipse([_wx-8,_wy-8,_wx+8,_wy+8], fill=W)
    if slug == "modular":
        _center_text(d, (188, 71), "THU", _font(26), W); _center_text(d, (255, 71), "24", _font(26), W)
        # Stock arcs (Koru ComplicationArc): 24px icon at the arc start,
        # value as textArc (font 24, r 50%-6, anchor start) in white,
        # min/max at the ends in grey. Angles are from north, clockwise;
        # bottom quadrants flip. NW progress is a yellow->orange gradient.
        _r_arc = 216  # bbox radius: PIL stroke grows inward, centreline stays at the measured 210
        for _seg in range(12):
            _a0 = 285 + _seg * 4.0
            _f = _seg / 11
            _gc = (int(255), int(230 - 90*_f), int(100 - 60*_f), 255)
            d.arc([225-_r_arc, 225-_r_arc, 225+_r_arc, 225+_r_arc], _a0 - 90, _a0 + 4.5 - 90, fill=_gc, width=11)
        def _arc_icon(_ang, _kind, _col):
            _a = math.radians(_ang - 90); _ix, _iy = 225 + _r_arc * math.cos(_a), 225 + _r_arc * math.sin(_a)
            if _kind == "heart": _heart(d, _ix, _iy, 11, _col)
            elif _kind == "heart_o": _heart_outline(d, _ix, _iy, 11, _col)
            elif _kind == "shoe": _shoe_glyph(d, _ix, _iy, 22, _col)
            elif _kind == "drop": _drop(d, _ix, _iy, 20, _col)
        _arc_icon(18, "heart_o", (103,255,139,255)); _arc_icon(100, "heart", (255,90,90,255)); _arc_icon(238, "shoe", (103,255,139,255)); _arc_icon(282, "drop", (255,170,140,255))
        for _txt, _mid, _sz, _col in [("78", 34, 25, W), ("68", 118, 25, W), ("52-137", 156, 23, W), ("5,275", 220, 25, W), ("10K", 260, 22, (184,184,184,255)), ("68°", 296, 25, W), ("50", 316, 22, (184,184,184,255)), ("70", 348, 25, (210,210,210,255))]:
            _arc_text(d, _txt, 212, _mid, _sz, _col, flip=90 < _mid < 270)
    if slug in ("bedtime",):
        # Stock bottom sample is the curved complication arc text
        # (bedtimemode complication-0 textArc): alarm glyph plus
        # "7:30AM" on the bottom arc, ink core (125,30,47) measured,
        # icon centre (171,347), letter centres at r126.
        _ac = (125,30,47,255)
        d.ellipse([162,338,180,356], outline=_ac, width=3); d.line([165,340,160,334], fill=_ac, width=3); d.line([177,340,182,334], fill=_ac, width=3); d.line([171,347,171,342], fill=_ac, width=2); d.line([171,347,176,350], fill=_ac, width=2)
        _arc_text(d, "7:30AM", 126, 180, 24, _ac, flip=True, spacing=1.05, font=_mode_arc_font(slug, 24), advance=False, cx=237, stroke=0)  # arc centre shifted +12: the alarm glyph occupies the left end (stock text centres at x237, letters 192-282)
    if slug in ("downtime", "school"):
        # Linear steps sample (Koru complication-container at
        # opacity .5): shoe glyph centre (197,134) and "5,275" ink
        # centre (238/234,136) measured on the stock previews, ink
        # cores (119,126,78) downtime / (167,141,88) school (the
        # container-dimmed face colour, drawn as solid RGB because
        # the preview is opaque).
        _scol = (119,126,78,255) if slug == "downtime" else (167,141,88,255)
        # Stock steps glyph is the side-profile shoe rotated toe-up
        # (measured bbox 24x18 at (185,125)-(209,143) on both mode
        # previews): render the profile into a tile, rotate, paste.
        from PIL import Image as _ShImg, ImageDraw as _ShDraw
        _sht = _ShImg.new("RGBA", (44, 44), (0,0,0,0)); _shd = _ShDraw.Draw(_sht); _shd._image = _sht
        _shoe_glyph(_shd, 22, 22, 30, _scol)
        _shd.line([(13,29),(24,17)], fill=(0,0,0,255), width=3); _shd.line([(21,31),(32,19)], fill=(0,0,0,255), width=3)  # sole stripes cut out of the glyph, as in the stock steps icon
        _sht = _sht.rotate(38, resample=_ShImg.BICUBIC, expand=False)
        d._image.paste(_sht, (197 - 22, 134 - 22), _sht); d = ImageDraw.Draw(img); d._image = img
        _center_text(d, (238 if slug == "downtime" else 234, 136), "5,275", _font(22, weight=700) if slug == "school" else _font(24), _scol)
        if slug == "school":
            _arc_text(d, "MAGGIE", 131, 180, 26, _defcol, flip=True, spacing=0.92, font=_mode_arc_font(slug, 26), letter_spacing=0, stroke=0)
    if slug == "bold_utility":
        _center_text(d, (163, 226), "THU 24", _font(55), (130,160,250,255))
        for _txt, _mid, _fl in [("34",348,False),("100",30,False),("28°",268,False),("68",196,True),("5,275",158,True)]: _arc_text(d, _txt, 216, _mid, 20, W, flip=_fl)
    if slug == "reveal":
        d.rounded_rectangle([191,271,255,305], radius=17, fill=(69,81,99,255))
        _center_text(d, (205, 160), "THU", _font(22), W)
        d.rounded_rectangle([232,145,273,175], radius=8, fill=(144,147,156,255))
        _center_text(d, (252, 160), "24", _font(20), W)
        _center_text(d, (223, 288), "36", _font(22), (167,198,250,255))
    return _png_bytes(img)

def write(path, content):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    if isinstance(content, bytes):
        open(path, "wb").write(content)
    else:
        open(path, "w").write(content)
def _bf_primary_size(slug):
    if slug == "digital_bold": return 172
    sz = [el[5] for el in SPEC[slug].get("digital", []) if isinstance(el[5], int)]
    return max(sz) if sz else 51

def bitmap_glyph_images(slug):
    # Own renders of the face's traced stock instance (fonts/
    # facefont-<slug>.ttf): glyph ink centred on advance x size
    # cells, so the live BitmapFont paints exactly what the PIL
    # Font path paints. For create the glyph bitmaps carry the
    # stock fur colour/texture per digit value; for digital_bold a
    # black outline separates overlapping digits, as in stock.
    if slug in _BF_CACHE: return _BF_CACHE[slug]
    from PIL import Image, ImageDraw
    _FONT_SLUG[0] = slug
    prim = _bf_primary_size(slug); ss = 3
    font = _font(prim * ss); font1 = _font(prim)
    fur = {"0": (168,206,88), "1": (170,220,130), "2": (205,110,40), "3": (240,140,160),
           "4": (242,175,135), "5": (140,200,220), "6": (150,220,180), "7": (250,200,90),
           "8": (208,186,74), "9": (217,107,217), ":": (250,230,150)}
    out = {}
    if slug == "create":
        for ch in "0123456789:":
            if ch == ":":
                tile = Image.new("RGBA", (60, 192), (0, 0, 0, 0))
                td = ImageDraw.Draw(tile)
                td.ellipse([18, 62, 42, 86], fill=(255, 255, 255, 255)); td.ellipse([18, 106, 42, 130], fill=(255, 255, 255, 255))
                out[ch] = tile; continue
            alpha = _goo_alpha(int(ch), 158, 192, tube_w=38, box=(0.30, 0.28, 0.70, 0.72))
            tile = Image.new("RGBA", (158, 192), (0, 0, 0, 0))
            solid = Image.new("RGBA", (158, 192), fur[ch] + (255,))
            solid.putalpha(alpha)
            tile = solid
            import random as _fr2
            rng = _fr2.Random(42 + ord(ch)); base = fur[ch]
            fringe = Image.new("RGBA", (158, 192), (0, 0, 0, 0))
            fd = ImageDraw.Draw(fringe)
            ap = alpha.load()
            for gy in range(1, 191):
                for gx in range(1, 157):
                    if ap[gx, gy] > 0 and (ap[gx + 1, gy] == 0 or ap[gx - 1, gy] == 0 or ap[gx, gy + 1] == 0 or ap[gx, gy - 1] == 0):
                        for _ in range(2):
                            f = rng.uniform(0.85, 1.2)
                            fd.line([(gx, gy), (gx + rng.randint(-5, 5), gy + rng.randint(-5, 5))],
                                    fill=tuple(min(255, int(c * f)) for c in base) + (220,), width=1)
            fringe.paste(tile, (0, 0), tile)
            sd = ImageDraw.Draw(fringe)
            for _ in range(14):
                gx, gy = rng.randrange(10, 148), rng.randrange(10, 182)
                if ap[gx, gy] > 200:
                    r = rng.randint(2, 4)
                    sd.line([(gx - r, gy), (gx + r, gy)], fill=(255, 255, 255, 235), width=1)
                    sd.line([(gx, gy - r), (gx, gy + r)], fill=(255, 255, 255, 235), width=1)
            out[ch] = fringe
        _BF_CACHE[slug] = out
        return out
    for ch in "0123456789:":
        adv = max(1, int(round(font1.getlength(ch))))
        tmp = ImageDraw.Draw(Image.new("RGBA", (4, 4)))
        bb = tmp.textbbox((0, 0), ch, font=font1)
        ink_w, ink_h = max(1, bb[2] - bb[0]), max(1, bb[3] - bb[1])
        tile = Image.new("RGBA", (prim * ss * 2, prim * ss * 2), (0, 0, 0, 0))
        td = ImageDraw.Draw(tile)
        cx, cy = tile.width // 2, tile.height // 2
        td.text((cx, cy), ch, font=font, fill=(255, 255, 255, 255), anchor="mm")
        box = tile.split()[3].getbbox()
        ink = tile.crop(box).resize((ink_w, ink_h), Image.LANCZOS) if box else tile
        cell = Image.new("RGBA", (adv, prim), (0, 0, 0, 0))
        if slug == "digital_bold":
            # Stock digits carry a thick black outline that does not
            # shrink the ink: dilated silhouette behind the glyph.
            from PIL import ImageFilter as _IF
            _r = max(3, int(prim * 0.046))
            _dil = ink.split()[3].filter(_IF.MaxFilter(_r * 2 + 1))
            _black = Image.new("RGBA", ink.size, (0, 0, 0, 255))
            _black.putalpha(_dil)
            cell.paste(_black, ((adv - ink_w) // 2, (prim - ink_h) // 2), _black)
        cell.paste(ink, ((adv - ink_w) // 2, (prim - ink_h) // 2), ink)
        if slug == "create" and ch != ":":
            # Fur: vertical colour gradient in the glyph, blotches on
            # '8', hair fringe outside the edge, white sparkles inside.
            import random as _fr
            rng = _fr.Random(42 + ord(ch))
            base = fur[ch]
            alpha = cell.split()[3]
            solid = Image.new("RGBA", cell.size, (0, 0, 0, 255))
            sp = solid.load(); ap = alpha.load()
            for gy in range(cell.height):
                f = 1.10 - 0.22 * (gy / max(1, cell.height - 1))
                for gx in range(cell.width):
                    if ap[gx, gy]:
                        sp[gx, gy] = tuple(min(255, int(c * f)) for c in base) + (ap[gx, gy],)
            if ch == "8":
                for _ in range(26):
                    bx, by = rng.randrange(cell.width), rng.randrange(cell.height)
                    bc = [(240, 120, 180), (120, 220, 200), (140, 200, 240)][rng.randrange(3)]
                    for gy in range(max(0, by - 9), min(cell.height, by + 9)):
                        for gx in range(max(0, bx - 13), min(cell.width, bx + 13)):
                            if ap[gx, gy] and ((gx - bx) / 13) ** 2 + ((gy - by) / 9) ** 2 < 1:
                                sp[gx, gy] = bc + (ap[gx, gy],)
            fringe = Image.new("RGBA", cell.size, (0, 0, 0, 0))
            fd = ImageDraw.Draw(fringe)
            for gy in range(1, cell.height - 1):
                for gx in range(1, cell.width - 1):
                    if ap[gx, gy] > 0 and (ap[gx + 1, gy] == 0 or ap[gx - 1, gy] == 0 or ap[gx, gy + 1] == 0 or ap[gx, gy - 1] == 0):
                        for _ in range(2):
                            f = rng.uniform(0.85, 1.2)
                            col = tuple(min(255, int(c * f)) for c in base) + (220,)
                            fd.line([(gx, gy), (gx + rng.randint(-5, 5), gy + rng.randint(-5, 5))], fill=col, width=1)
            fringe.paste(solid, (0, 0), solid)
            sd = ImageDraw.Draw(fringe)
            for _ in range(14):
                gx, gy = rng.randrange(6, max(7, cell.width - 6)), rng.randrange(6, max(7, cell.height - 6))
                if ap[gx, gy] > 200:
                    r = rng.randint(2, 4)
                    sd.line([(gx - r, gy), (gx + r, gy)], fill=(255, 255, 255, 235), width=1)
                    sd.line([(gx, gy - r), (gx, gy + r)], fill=(255, 255, 255, 235), width=1)
            cell = fringe
        out[ch] = cell
    _BF_CACHE[slug] = out
    return out

def bitmap_glyph_pngs(slug):
    if slug in ("bedtime", "downtime", "school"):
        _d = os.path.join(ROOT, slug, "src/main/res/drawable")
        _all_ok = all(os.path.exists(os.path.join(_d, f"bf_{'colon' if _c == ':' else _c}.png")) for _c in "0123456789:")
        if _all_ok:
            from PIL import Image
            _res = {}
            for _c in "0123456789:":
                _p = os.path.join(_d, f"bf_{'colon' if _c == ':' else _c}.png")
                _im = Image.open(_p)
                _res[_c] = (open(_p, "rb").read(), _im.width, _im.height)
            return _res
    return {ch: (_png_bytes(img), img.width, img.height) for ch, img in bitmap_glyph_images(slug).items()}

def bf_glyphs(slug):
    return bitmap_glyph_pngs(slug)

def _bf_font_xml(slug):
    chars = ""
    for ch, (_b, w, h) in sorted(bitmap_glyph_pngs(slug).items()):
        res = "bf_colon" if ch == ":" else f"bf_{ch}"
        chars += f'<Character name="{ch}" resource="{res}" width="{w}" height="{h}"/>'
    return f'<BitmapFonts><BitmapFont name="traced">{chars}</BitmapFont></BitmapFonts>'

def main():
    ensure_face_fonts()
    only = sys.argv[1:] or [f[0] for f in FACES]
    for slug, label, is_digital, accent in FACES:
        if slug not in only: continue
        mod = os.path.join(ROOT, slug); pkg = "com.vayunmathur.watch.watchfacepush." + slug.replace("_", "") + ("face" if slug == "abstract" else "")
        gradle = '''plugins {
    alias(libs.plugins.android.application)
}

// Resource-only WFF face: no Kotlin/code (android:hasCode=false).
// Build types, signing and versioning mirror common-conventions-app
// (dev initialised from release and debug-signed, release gated on the
// RELEASE_* properties, versionCode/versionName from the root version.txt
// with -PversionCodeOverride support) without applying that convention:
// it would pull Compose, Kotlin and KSP into a hasCode=false module.
val versionLines = File(rootDir, "version.txt").readLines()
val releaseVersionCode = versionLines.getOrNull(0)?.trim()?.toIntOrNull()
    ?: throw GradleException("Invalid version.txt: first line must be the integer versionCode.")
val appVersionName = versionLines.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
    ?: throw GradleException("Invalid version.txt: second line (versionName) is blank.")
val appVersionCode = (findProperty("versionCodeOverride") as String?)?.trim()
    ?.takeIf { it.isNotEmpty() }?.let {
        it.toIntOrNull()?.takeIf { code -> code > 0 }
            ?: throw GradleException("Invalid -PversionCodeOverride='$it': expected a positive integer.")
    } ?: releaseVersionCode
val releaseSigningPropertyNames = listOf(
    "RELEASE_STORE_FILE", "RELEASE_STORE_PASSWORD", "RELEASE_KEY_ALIAS", "RELEASE_KEY_PASSWORD",
)
val missingReleaseSigningProperties = releaseSigningPropertyNames.filter {
    (findProperty(it) as? String)?.trim().isNullOrEmpty()
}
val releaseSigningFailureMessage =
    "Release signing is not configured for $path: missing Gradle properties: " +
        missingReleaseSigningProperties.joinToString(", ") +
        ". Refusing to build a release variant signed with the debug key. " +
        "Set all of ${releaseSigningPropertyNames.joinToString(", ")} " +
        "(e.g. in ~/.gradle/gradle.properties or with -P<name>=<value>) and re-run. Dev builds are unaffected."

extensions.configure<com.android.build.api.variant.ApplicationAndroidComponentsExtension> {
    // Only dev and release ship; AGP forbids removing the debug build type,
    // so its variants are disabled instead (the debug signing config stays).
    beforeVariants(selector().withBuildType("debug")) { variant ->
        variant.enable = false
    }
}

android {
    enableKotlin = false
    namespace = "PKG"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }
    defaultConfig {
        applicationId = "PKG"
        minSdk = 36
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersionName
    }
    testBuildType = "dev"
    signingConfigs {
        // Only create the release config when every required property is
        // present; release builds are gated on it below, dev keeps debug.
        if (missingReleaseSigningProperties.isEmpty()) {
            create("release") {
                storeFile = file(project.property("RELEASE_STORE_FILE") as String)
                storePassword = project.property("RELEASE_STORE_PASSWORD") as String
                keyAlias = project.property("RELEASE_KEY_ALIAS") as String
                keyPassword = project.property("RELEASE_KEY_PASSWORD") as String
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
                enableV4Signing = true
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            // Without a release config this still names debug so dev
            // (initWith(release)) keeps developer signing; a real release
            // build never reaches signing in that state (gate below).
            signingConfig = if (signingConfigs.findByName("release") != null) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
        create("dev") {
            initWith(getByName("release"))
            isMinifyEnabled = false
            isShrinkResources = false
            isDebuggable = false
            matchingFallbacks += listOf("debug", "release")
        }
    }
}

// Fail release builds loudly when release signing is not configured (same
// gate as common-conventions-app; execution-time and release-scoped so dev
// builds, lint and configuration keep working without the release key).
if (missingReleaseSigningProperties.isNotEmpty()) {
    val verifyReleaseSigning = tasks.register("verifyReleaseSigning") {
        group = "verification"
        description = "Fails if the release signing properties are not configured."
        val failureMessage = releaseSigningFailureMessage
        doLast {
            throw GradleException(failureMessage)
        }
    }
    tasks.configureEach {
        if (
            name == "preReleaseBuild" ||
            name == "assembleRelease" ||
            name == "bundleRelease" ||
            name == "packageRelease"
        ) {
            dependsOn(verifyReleaseSigning)
        }
    }
}
'''.replace("PKG", pkg)
        write(os.path.join(mod, "build.gradle.kts"), gradle)
        write(os.path.join(mod, "src/main/AndroidManifest.xml"),
              '<?xml version="1.0" encoding="utf-8"?>\n<manifest xmlns:android="http://schemas.android.com/apk/res/android">\n    <uses-feature android:name="android.hardware.type.watch" android:required="true" />\n    <!-- WFF faces are resource-only: hasCode=false, no service class. -->\n    <application android:hasCode="false" android:label="@string/watch_face_name">\n        <meta-data android:name="com.google.android.wearable.standalone" android:value="true" />\n        <property android:name="com.google.wear.watchface.format.version" android:value="4" />\n    </application>\n</manifest>\n')
        write(os.path.join(mod, "src/main/res/values/strings.xml"),
              f'<?xml version="1.0" encoding="utf-8"?>\n<resources>\n    <string name="watch_face_name">{label.replace("&", "&amp;")}</string>\n</resources>\n')
        _spec0 = SPEC[slug]
        _editable = "true" if (_spec0.get("slots") or slug in ARC_SLOTS or _spec0.get("arc_slot") or _spec0.get("flavor_opts") or _spec0.get("flavor") or _spec0.get("layout") or slug in ("reveal", "bedtime", "downtime", "school", "pilot_bold", "analog_bold", "pilot", "field", "curry", "chronograph", "arts_culture", "colorform", "analog_arcs")) else "false"
        write(os.path.join(mod, "src/main/res/xml/watch_face_info.xml"),
              f'<?xml version="1.0" encoding="utf-8"?>\n<WatchFaceInfo>\n    <Preview value="@drawable/preview" />\n    <Category value="CATEGORY_EMPTY" />\n    <Editable value="{_editable}" />\n</WatchFaceInfo>\n')
        write(os.path.join(mod, "src/main/res/raw/watchface.xml"), watchface(slug, is_digital, accent))
        write(os.path.join(mod, "src/main/res/drawable/bg.png"), bg_png(slug))
        if slug == "analog" and SPEC[slug].get("flavor_opts") and SPEC[slug].get("dial_accent"):
            _base, _dial = dial_layers(slug)
            write(os.path.join(mod, "src/main/res/drawable/dial_base.png"), _base)
            write(os.path.join(mod, "src/main/res/drawable/dial.png"), _dial)
        _face_font_bytes = (_build_face_font_bytes(slug) if slug in ("adventure", "concentric", "pilot", "pilot_bold")
                            else open(os.path.join(ROOT, "fonts", _face_font_file(slug)), "rb").read())
        _write_ttf_if_changed(os.path.join(mod, "src/main/res/font/facefont.ttf"), _face_font_bytes)
        if slug in ARC_FONT:
            _write_ttf_if_changed(os.path.join(mod, "src/main/res/font/arcfont.ttf"), _arc_font_bytes(slug))
        stale_preview = os.path.join(mod, "src/main/res/drawable/preview.xml")
        if os.path.exists(stale_preview): os.remove(stale_preview)
        _CUSTOM_HAND_FACES = {"analog_arcs", "chronograph", "corsa", "curry", "pilot", "pilot_bold"}
        if SPEC[slug]["mode"] in ("analog", "hybrid") or slug == "weave":
            _spec = SPEC[slug]
            for name, w, h, c, ol in [("hour_hand", _spec.get("hw", 22), _spec.get("hour_len", 165) + _spec.get("hour_tail", 15), _spec["hh"], _spec.get("outline_h", False)), ("minute_hand", _spec.get("mw", 16), _spec.get("min_len", 195) + _spec.get("min_tail", 20), _spec["mh"], _spec.get("outline_m", False)), ("second_hand", _spec.get("sw", 6), _spec.get("sec_len", 205) + _spec.get("sec_tail", 35), "#FFFFFFFF", False)]:
                _hpath = os.path.join(mod, f"src/main/res/drawable/{name}.png")
                if slug in _CUSTOM_HAND_FACES and os.path.exists(_hpath):
                    continue
                if name == "second_hand" and _spec.get("sec_style") == "dot":
                    blob = dot_hand_png(w, h, "#FFFFFFFF")
                elif slug == "abstract" and name == "hour_hand" and _spec.get("hour_gap", 0):
                    blob = segment_hand_png(w, h, c, (_spec["hour_len"] - _spec["hour_gap"]) / max(h, 1))
                elif slug == "abstract" and name == "minute_hand":
                    blob = segment_hand_png(w, h, c, (_spec["min_len"] - _spec["min_gap"]) / max(h, 1))
                elif _spec.get("flavor_opts") and name == "hour_hand":
                    blob = hand_png(w, h, "#FFFFFFFF", ol, _spec.get("outline_wt", 3), shadow=bool(_spec.get("hand_shadow")))
                elif slug in ("chronograph", "weave") and name in ("hour_hand", "minute_hand"):
                    # Weave tubes keep their inner cut-out; chronograph
                    # main hands are solid in the stock preview.
                    _slot = (8 if name == "hour_hand" else 4) if slug == "weave" else (8 if name == "hour_hand" else 4) if slug == "chronograph" else 0
                    _sfill = {"hour_hand": "#FF9BA79B", "minute_hand": "#FF747C70"}.get(name) if slug == "chronograph" else None
                    blob = hand_png(w, h, c, ol, _spec.get("outline_wt", 3), slot=_slot, slot_fill=_sfill)
                else:
                    blob = hand_png(w, h, c, ol, _spec.get("outline_wt", 3), shadow=bool(_spec.get("hand_shadow")))
                write(_hpath, blob)
                stale = os.path.join(mod, f"src/main/res/drawable/{name}.xml")
                if os.path.exists(stale): os.remove(stale)
        if slug == "colorform":
            for _v in range(10):
                _tp = os.path.join(mod, f"src/main/res/drawable/digit_t_{_v}.png")
                _bp = os.path.join(mod, f"src/main/res/drawable/digit_b_{_v}.png")
                if not os.path.exists(_tp): write(_tp, digit_bitmap(_v, 0))
                if not os.path.exists(_bp): write(_bp, digit_bitmap(_v, 1))
            write(os.path.join(mod, "src/main/res/drawable/cf_drops.png"), cf_drops_png())
        if slug in BF_SIZES:
            for _ch, _g in bf_glyphs(slug).items():
                if slug == "create" and _ch != ":": continue
                _blob = _g[0] if isinstance(_g, tuple) else _png_bytes(_g)
                write(os.path.join(mod, f"src/main/res/drawable/bf_{'colon' if _ch == ':' else _ch}.png"), _blob)
        if slug == "ink":
            for _fi in range(10):
                _ip = os.path.join(mod, f"src/main/res/drawable/ink_anim_{_fi}.png")
                if not os.path.exists(_ip): write(_ip, ink_frame_png(_fi))
        if slug == "chronograph":
            _sp = os.path.join(mod, "src/main/res/drawable/subdial_hand.png")
            if not os.path.exists(_sp): write(_sp, subdial_hand_png())
        # Bitmap preview, rendered last (after every bitmap asset the
        # XML references exists on disk) by interpreting the XML just
        # written above: preview == live by construction.
        _prev_img, _prev_unsupported = render_preview_from_xml(slug)
        if _prev_unsupported:
            print(f"preview {slug}: unsupported {_prev_unsupported}")
        write(os.path.join(mod, "src/main/res/drawable/preview.png"), _png_bytes(_prev_img, optimize=(slug in N2_FACES)))
        gname = "watch-faces-" + slug.replace("_", "")
        _dial_desc = "pure WFF elements (no `bg.png`)" if slug in ("pilot", "pilot_bold") else "dial in `res/drawable/bg.png`"
        write(os.path.join(mod, "AGENTS.md"),
              f"# AGENTS.md \u2014 watch-faces/{slug}/ (':{gname}')\n\n> Resource-only Watch Face Format face. Global rules in root `AGENTS.md` apply.\n\n- WFF v4 (Wear OS 6/API 36), `android:hasCode=\"false\"`, no code/service.\n- Package `{pkg}`: Watch Face Push faces for the Watch app (`com.vayunmathur.watch`) must be named `<client>.watchfacepush.<name>`; the Watch app pushes it via Watch Face Push; standalone `adb install` also works.\n- Face definition: `src/main/res/raw/watchface.xml`; metadata: `src/main/res/xml/watch_face_info.xml`; {_dial_desc}, bitmap `res/drawable/preview.png`.\n- Signing/build types mirror `common-conventions-app` without applying it (dev is debug-signed, release needs the `RELEASE_*` properties, version from root `version.txt`).\n- Regenerate from `watch-faces/generate_wff.py`; verify with official wff-validator v4 + the Push validator (`watch-faces/apks/README.md`) + `./gradlew :{gname}:assembleDev :{gname}:lintVitalRelease`. The validated APK and its token live in `watch-faces/apks/`.\n")
        print("generated", slug)
    # Shared Push catalogue (single source: this face table), used by
    # the phone Watch app to offer faces and by :watch:wear to push
    # them. Tokens are not here: they bind to exact APK bytes and
    # live with the validated APKs in watch-faces/apks/tokens.json.
    entries = []
    for slug, label, _is_digital, _accent in FACES:
        name = slug.replace("_", "") + ("face" if slug == "abstract" else "")
        preview_class = "".join(part.capitalize() for part in slug.split("_")) + "WatchFaceService"
        entries.append(
            f'    PushFace("{slug}", "{label}", '
            f'"com.vayunmathur.watch.watchfacepush.{name}", "{name}.apk", "{preview_class}"),'
        )
    catalogue = (
        "package com.vayunmathur.library.wearlink.watchfaces\n\n"
        "// Generated by watch-faces/generate_wff.py; do not hand-edit.\n"
        "// One entry per face in the stock Create Watch Face (rwf)\n"
        "// inventory, as an original redraw in watch-faces/<slug>/.\n"
        "/** Watch Face Push faces the phone Watch app can add to the watch. */\n"
        "object PushFaces {\n"
        "    val faces: List<PushFace> = listOf(\n"
        + "\n".join(entries)
        + "\n    )\n\n"
        "    fun bySlug(slug: String): PushFace? = faces.firstOrNull { it.slug == slug }\n}\n"
    )
    write(
        os.path.join(
            ROOT, "..", "library", "wearlink", "src", "main", "java",
            "com", "vayunmathur", "library", "wearlink", "watchfaces",
            "PushFaces.kt",
        ),
        catalogue,
    )
    print("generated push catalogue")
if __name__ == "__main__":
    main()
