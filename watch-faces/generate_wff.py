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
import math, os, re, shutil, struct, sys, zlib
ROOT = os.path.dirname(os.path.abspath(__file__))
SRC_PREVIEWS = os.path.join(ROOT, "..", "watch-wear", "src", "main", "res", "drawable")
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
 "analog":       dict(mode="analog", dial="analog", center_hollow=True, hh="#FFA2C2F7", mh="#FFFFFFFF", sh="#FF2E5FB0", hw=46, mw=13, sw=5, hour_len=152, min_len=204, sec_len=206, center=12, slots=[(177,282,96,"hr")], ambient_dim=True, dial_accent="#FFA2C2F7", center_tint=2, flavor_opts=[("blue","Blue","#FFA2C2F7 #FFA2C2F7 #FF2E5FB0"),("sage","Sage","#FFCCE4DF #FFCCE4DF #FF9ECEC4"),("pink","Pink","#FFFABBFF #FFFABBFF #FFE040FB"),("amber","Amber","#FFFFD54F #FFFFD54F #FFF9AB78")]),
 "pilot":        dict(mode="analog", dial="pilot", hh="#FFCCE4DF", mh="#FFFFFFFF", sh="#FF9ECEC4", hw=30, mw=10, sw=3, hour_len=152, min_len=204, sec_len=206, center=14, center_hollow=True, outline_h=True, ambient_dim=True, dial_accent="#FFCCE4DF", center_tint=0, flavor_opts=[("sage","Sage","#FFCCE4DF #FFCCE4DF #FF9ECEC4"),("blue","Blue","#FFA2C2F7 #FFA2C2F7 #FF2E5FB0"),("pink","Pink","#FFFABBFF #FFFABBFF #FFE040FB"),("amber","Amber","#FFFFD54F #FFFFD54F #FFF9AB78")]),
 "concentric":   dict(mode="digital", dial="concentric", digital=[("hh",45,135,210,180,110,"#FFE8E2D9"),("mm",268,192,124,64,38,"#FFE8E2D9")], slots=[(288,49,100,"generic"),(332,175,100,"generic"),(288,301,100,"generic")]),
 "digital_bold": dict(mode="digital", dial="plain", flavor_default="bubblegum", digital=[("quad",43,43,363,363,202,["[CONFIGURATION.themeColor.0]","[CONFIGURATION.themeColor.1]","[CONFIGURATION.themeColor.2]","[CONFIGURATION.themeColor.3]"])], flavor_opts=[("bubblegum","Bubble Gum","#FFFFCBC9 #FFF99586 #FFFDB78F #FFFFCAED"),("aqua","Aqua","#FFA8E6E0 #FF7ED3C6 #FFBFE8F5 #FF8AB4F8"),("spearmint","Spearmint","#FFC8EBA8 #FF8FD694 #FFE8F5C8 #FFA8DAB5"),("lime","Lime","#FFE8F59A #FFC5FE4B #FFFDE293 #FFA8DAB5"),("melon","Melon","#FFFFD9A8 #FFF99586 #FFFFCBC9 #FFFDB78F"),("pomelo","Pomelo","#FFFFE8A8 #FFF9AB78 #FFFFD9C8 #FFF99586")]),
 "modular":      dict(mode="digital", dial="modular", layout=True, digital=[("hh:mm",0,98,450,143,135,"#FFFFFFFF","MEDIUM")], slots=[(37,247,113,"generic","HEART_RATE"),(169,308,113,"generic","EMPTY"),(300,247,113,"generic","EMPTY")]),
 "analog_arcs":  dict(mode="analog", dial="arcs", hh="#FFB0E8EC", mh="#FFFFFFFF", sh="#FF26C6DA", hw=30, mw=12, sw=4, hour_len=152, min_len=204, sec_len=206, center=14, outline_h=True, slots=[(178,111,94,"icon_hr"),(71,207,94,"hr"),(288,207,94,"generic","DATE"),(178,303,94,"steps")], ambient_dim=True),
 "analog_bold":  dict(mode="analog", dial="analogbold", center_hollow=True, analog_rect=(40, 40, 370, 370), hh="#FFFABBFF", mh="#FFFFFFFF", sh="#FFE040FB", hw=36, mw=10, sw=3, hour_len=152, min_len=204, sec_len=206, center=14, center_color="#FFFABBFF", ambient_dim=True, dial_accent="#FFA279A5", center_tint=1, flavor_opts=[("pink","Pink","#FFA279A5 #FFFABBFF #FFE040FB"),("blue","Blue","#FF7C9CD6 #FFA2C2F7 #FF2E5FB0"),("sage","Sage","#FF8FAE9F #FFCCE4DF #FF9ECEC4"),("amber","Amber","#FFC79A3B #FFFFD54F #FFF9AB78")]),
 "pilot_bold":   dict(mode="analog", dial="pilotbold", center_hollow=True, analog_rect=(35, 35, 380, 380), hh="#FFCCE4DF", mh="#FFFFFFFF", sh="#FF9ECEC4", hw=50, mw=10, sw=3, hour_len=152, min_len=204, sec_len=206, center=14, ambient_dim=True, dial_accent="#FFCCE4DF", center_tint=0, flavor_opts=[("sage","Sage","#FFCCE4DF #FFCCE4DF #FF9ECEC4"),("blue","Blue","#FFA2C2F7 #FFA2C2F7 #FF2E5FB0"),("pink","Pink","#FFFABBFF #FFFABBFF #FFE040FB"),("amber","Amber","#FFFFD54F #FFFFD54F #FFF9AB78")]),
 "adventure":    dict(mode="digital", dial="adventure", flavor=True, digital=[("hh:mm",115,105,220,98,84,"[CONFIGURATION.themeColor.0]")], slots=[(98,253,103,"comp_hr"),(248,253,103,"comp_steps")]),
 "field":        dict(mode="analog", dial="field", hh="#FFFFBDF8", mh="#FFFFBDF8", sh="#FFFF51FA", hw=28, mw=28, sw=3, hour_len=112, min_len=150, sec_len=172, center=42, center_color="#FFFFBDF8", outline_h=True, outline_m=True, ambient_dim=True),
 "expedition":   dict(mode="digital", dial="expedition", bulb_style="arc", hh="#FFC5FE4B", digital=[("hh:mm",45,145,360,58,57,"#FFFFFFFF","MEDIUM")], slots=[(128,249,87,"generic"),(236,249,87,"steps")]),
 "pacific":      dict(mode="analog", dial="pacific", hh="#FFA2C2F7", mh="#FFFFFFFF", sh="#FF2E5FB0", hw=44, mw=10, sw=3, hour_len=152, min_len=204, sec_len=206, center=12, ambient_dim=True, dial_accent="#FFA2C2F7", center_tint=2, flavor_opts=[("blue","Blue","#FFA2C2F7 #FFA2C2F7 #FF2E5FB0"),("sage","Sage","#FFCCE4DF #FFCCE4DF #FF9ECEC4"),("pink","Pink","#FFFABBFF #FFFABBFF #FFE040FB"),("amber","Amber","#FFFFD54F #FFFFD54F #FFF9AB78")]),
 "chronograph":  dict(mode="hybrid", dial="chrono", hh="#FF5F6368", mh="#FF202124", sh="#FF202124", hw=19, mw=15, hour_len=122, min_len=161, sec_len=205, center=8, no_second=True, ambient_dim=True, digital=[("hh:mm",125,126,200,44,26,"#FF202124")], slots=[]),
 "vista":        dict(mode="digital", dial="vista", digital=[("hh:mm",104,73,200,72,64,"#FFFFFFFF","LIGHT")]),
 "large_scale":  dict(mode="digital", dial="largescale", digital=[("hh:mm",0,86,450,139,150,"#FFC7FF81")], slots=[(138,232,173,"ring_hr")]),
 "bold_utility": dict(mode="digital", dial="boldutility", sec_color="#FFD9F99D", sec_size=55, digital=[("hh",91,34,191,189,148,"#FFB8C5FF"),("mm",91,223,191,189,148,"#FFB8C5FF")], slots=[(296,179,91,"sec"),(121,300,87,"hr"),(243,300,87,"steps")]),
 "reveal":       dict(mode="digital", dial="reveal", digital=[("hh:mm",25,182,400,77,75,"#FFFFFFFF")], slots=[(101,30,94,"generic","EMPTY"),(259,30,94,"generic","EMPTY"),(11,178,94,"generic","EMPTY"),(345,178,94,"generic","EMPTY"),(101,326,94,"generic","EMPTY"),(259,326,94,"generic","EMPTY")]),
 # Prime stock: WordClockWatchFaceService/jtn case2 (192 grid x2.34375);
 # hour colour = colourway color-b, default Pomelo #F8908B (jac.java:142),
 # flavours A06/A16/A33/A24 color-b below (jac.java:142,162,178,194).
 "prime":        dict(mode="digital", dial="plain", prime=True, flavor_default="pomelo", flavor_opts=[("pomelo","Pomelo","#FFF8908B"),("spearmint","Spearmint","#FF9DF8AB"),("aqua","Aqua","#FF99F3FF"),("peach","Peach","#FFFFB891")]),
 # Corsa stock = RushHour Koru (480 scaler x0.9375): digital 76,160,132x68
 # @40 color-a (rushhour/main.css:75,84-85, theme fallback #9da8b2);
 # minute hand path tip160 w24 color-b #b6d7fc (main.css:387-388,354);
 # hours-ring 155,308,130 @48 (main.css:329,339); bulbs 204,72,108 and
 # 296,224,108 arc-width4 (main.css:203-204,207).
 "corsa":        dict(mode="hybrid", dial="corsa", hh="#FFB6D7FC", mh="#FFB6D7FC", sh="#FFB6D7FC", hw=14, mw=23, hour_len=59, min_len=150, min_tail=32, sec_len=205, center=23, center_color="#FFB6D7FC", no_second=True, hide_hour=True, digital=[("hh:mm",71,150,124,64,38,"#FF9DA8B2")], bulb=("#FF181620",["#FFB6D7FC"],4), slots=[(191,67,101,"generic"),(278,210,101,"generic")]),
 # Rotation stock: RotationWatchFaceService/jrp case3 (192x2.34375);
 # hands jsd19 hour 75x19 q-10, jsd2 minute 93x11 q-6, jrz4 second
 # tip87+4 stroke2 (x2.34375: tips 152/204/204, widths 45/26/5);
 # colours Skyrise A02 f/i/l #D4DDFF/#323AFF/#FD7272 (jry/jrp case6);
 # slots APK res/kk.xml left/top/right/bottom (36,74,80,118) etc.
 "rotation":     dict(mode="analog", dial="rotation", hh="#FFD4DDFF", mh="#FF323AFF", sh="#FFFD7272", hw=45, mw=26, sw=5, hour_len=152, min_len=204, sec_len=204, hour_tail=23, min_tail=14, sec_tail=9, center=0, ambient_dim=True, slots=[(84,173,103,"generic"),(173,84,103,"generic"),(263,173,103,"generic"),(173,263,103,"generic")]),
 # Create stock = BananaFonts Koru (480x0.9375): stacked digit images
 # 159x200 centres (150,131),(299,131),(150,319),(299,319) ->
 # quad bbox 76,37,298x375 (bananafonts digital_clock.defs:9-18).
 "create":       dict(mode="digital", dial="plain", layout=True, digital=[("quad",76,37,298,375,152,["#FFA8E063","#FFF6C177","#FFF2994A","#FFD96BD9"])], slots=[]),
 "active":       dict(mode="digital", dial="active", digital=[("hh:mm",38,178,221,94,68,"#FFE1BEE7")], bulb=("#FF322B42",["#FFBC6076"],11), slots=[(94,73,90,"generic","EMPTY"),(206,47,113,"generic","EMPTY"),(281,159,131,"generic","EMPTY"),(94,287,90,"generic","EMPTY"),(206,291,113,"generic","EMPTY")]),
 # Mode faces Koru: bedtime clock @120 at width<=450 (bedtimemode/
 # main.css:24-27), arc text @32 r33%; downtime/school @140 on 480 ->
 # 131 (main.css:7), mode arc @28 r140->131 (main.css:4). Only the
 # theme.css fallback colour the clock actually uses ships as a flavour.
 "bedtime":      dict(mode="digital", dial="bedtime", flavor_default="vermillion", flavor_opts=[("vermillion","Vermillion","#FFFA3D5F")], digital=[("hh:mm",15,140,420,170,120,"[CONFIGURATION.themeColor.0]","EXTRA_BOLD")]),
 "downtime":     dict(mode="digital", dial="downtime", flavor_default="jade", flavor_opts=[("jade","Jade","#FFFDECA0")], digital=[("hh:mm",15,140,420,170,131,"[CONFIGURATION.themeColor.0]","MEDIUM")]),
 "school":       dict(mode="digital", dial="school", flavor_default="marigold", flavor_opts=[("marigold","Marigold","#FFFFD786")], digital=[("hh:mm",15,140,420,170,131,"[CONFIGURATION.themeColor.0]","BLACK")]),
 "track":        dict(mode="digital", dial="track", bulb="#FF242428", layout=True, digital=[("hh",164,178,128,97,107,"#FFDEFFCE"),("mm",159,276,132,97,107,"#FF7FF0FF")], slots=[]),  # Track2: jtc.java:9-13 stacked RectFs font54, grid228; perimeter tracker is track_arc_slot() (jtl aA/W/U)
 "time_in_time": dict(mode="analog", dial="timeintime", bulb="#FF2A2128", hh="#FFFFCAED", mh="#FFFFFFFF", sh="#FFF48FB1", hw=21, mw=5, sw=2, hour_len=83, min_len=121, sec_len=125, center=6, ambient_dim=True, analog_rect=(12,89,272,272), slots=[(258,47,101,"weather"),(310,174,101,"date_slot"),(258,302,101,"hr")]),  # TimeInTime subdial jsu.java:109-137, 192 grid
 "abstract":     dict(mode="analog", dial="plain", bulb="#FF242428", hh="#FF949494", mh="#FFFFFFFF", sh="#FFB0B0B0", hw=32, mw=14, sw=27, hour_len=135, min_len=191, sec_len=207, center=0, sec_style="dot", hour_gap=18, min_gap=138, ambient_dim=True, slots=[(175,281,101,"generic")]),  # Abstract fmm case14, 192 grid
 "arts_culture": dict(mode="digital", dial="arts", arts_digits=True, digital=[]),
 "colorform":    dict(mode="digital", dial="colorform", layout=True, digital=[("quad",76,38,298,375,188,["#FFF2994A","#FFA8E063","#FF7ED3E8","#FFB39DDB"])], slots=[(169,311,113,"generic")]),  # BananaFonts stacked digits 159x200 on 480 canvas (bananafonts/symbols/digital_clock.defs), 480->450
 "shapes":       dict(mode="analog", dial="shapes", bulb="#FF281212", hh="#FFEA4335", mh="#FFFFFFFF", sh="#FFFAD2CF", hw=32, mw=8, sw=2, hour_len=135, min_len=199, sec_len=205, center=9, ambient_dim=True, slots=[(173,281,101,"generic")]),  # Shapes jrp.java case7 + jar/jsh: hour rect 65x13.5 tip57.5, minute line 87 stroke3.5, second line 88 stroke1; default colourway jsg.java a (#EA4335/#FFFFFF/#FAD2CF), 192 grid; bottom bulb jse.java case14
 "ink":          dict(mode="analog", dial="ink", bulb="#FF1A1A1E", hh="#FFFFFFFF", mh="#FFFFFFFF", sh="#FFE8EAED", hw=32, mw=8, sw=2, hour_len=135, min_len=199, sec_len=205, center=18, center_hollow=True, outline_h=True, ambient_dim=True, slots=[(175,68,101,"generic"),(175,281,101,"generic"),(68,175,101,"generic"),(281,175,101,"generic")]),  # TidalPool (=Ink) jrp.java case10: same hand builders as Shapes (jar.j/jar.a/jar.e), 192 grid; 4 bulb slots jsu.java cases 0-2 + jse.java case20 (left/top/right/bottom)
 "weave":        dict(mode="digital", dial="weave", bulb="#FF1C2B1C", layout=True, hh="#FF8BC34A", mh="#FFFFFFFF", sh="#FFC6FF00", hw=19, mw=19, sw=6, hour_len=127, min_len=174, sec_len=206, center=23, digital=[("hh",163,75,124,150,188,"#FFC6FF00"),("mm",163,225,124,150,188,"#FFC6FF00")], slots=[(23,169,113,"generic"),(315,169,113,"generic")]),  # Tubes (=Weave): vertical clock x174 y80 w132 h320 font200, bulbs x24/x336 y180 w120 (tubes/main.css digital_vertical), analog hands Hour 20x135/Min 20x185/Sec 6x220 centre r12, 480->450
 "curry":        dict(mode="hybrid", dial="curry", hh="#FFC2C6D2", mh="#FFC2C6D2", sh="#FFF0795A", hw=15, mw=8, sw=8, hour_len=126, min_len=161, sec_len=161, center=19, digital=[("hh:mm:ss",100,135,250,34,26,"#FFF0795A")], slots=[]),  # SCAnalog (=Curry): hour svg 16x143 y-9, minute/second 8x181 y-9, pinion r10, digital font28 (scanalog/main.css), 480->450; fallback colours scanalog/theme.css (#C2C6D2/#F0795A)
}
def C(color):  # #AARRGGBB -> (R, G, B, A)
    return tuple(int(color[i:i + 2], 16) for i in (3, 5, 7, 1))
def dclock(fmt, x, y, w, h, size, color, weight="BOLD", ambient=False, width=None):
    var = '<Variant mode="AMBIENT" target="alpha" value="190"/>' if ambient else ""
    wat = f' width="{width}"' if width else ""
    return (f'<DigitalClock x="0" y="0" width="450" height="450"><TimeText format="{fmt}" hourFormat="SYNC_TO_DEVICE" align="CENTER" x="{x}" y="{y}" width="{w}" height="{h}">'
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
        centre += '</PartDraw>'
    _hour = '' if spec.get('hide_hour') else (f'<HourHand resource="hour_hand" x="{cx - hw // 2}" y="{cy - hl}" width="{hw}" height="{hl + ht}" pivotX="0.5" pivotY="{hl / (hl + ht):.5f}"{hour_tint}>{amb}</HourHand>')
    return (f'<AnalogClock x="{rx}" y="{ry}" width="{rw}" height="{rh}">{_hour}'
            f'<MinuteHand resource="minute_hand" x="{cx - mw // 2}" y="{cy - ml}" width="{mw}" height="{ml + mt}" pivotX="0.5" pivotY="{ml / (ml + mt):.5f}">{amb}</MinuteHand>'
            f'{sec}</AnalogClock>'
            + centre)
def _parttext(x, y, w, h, size, color, template, params, align="CENTER", ambient=220, angle=None, weight="BOLD"):
    if not params:
        inner = f'<![CDATA[{template}]]>'
    else:
        ps = "".join(f'<Parameter expression="{p}"/>' for p in params)
        inner = f'<Template><![CDATA[{template}]]>{ps}</Template>'
    ang = f' angle="{angle}"' if angle is not None else ''
    return (f'<PartText x="{x}" y="{y}" width="{w}" height="{h}"{ang}><Variant mode="AMBIENT" target="alpha" value="{ambient}"/><Text align="{align}"><Font family="facefont" size="{size}" weight="{weight}" color="{color}">'
            f'{inner}</Font></Text></PartText>')

ALL_SLOT_TYPES = "SHORT_TEXT LONG_TEXT MONOCHROMATIC_IMAGE SMALL_IMAGE PHOTO_IMAGE RANGED_VALUE GOAL_PROGRESS WEIGHTED_ELEMENTS"
def comp_types(w, h, color="#FFFFFFFF", text_size=26, short_inner=None, framed=False, bulb=None, style="stock", ring_color=None):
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
    if w >= h * 1.8:  # ComplicationLinear: icon left, then text
        _is = max(18, h - 16)
        _ts = max(16, min(26, h - 14))
        short = (f'<PartImage x="10" y="{(h - _is)//2}" width="{_is}" height="{_is}"><Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]"/></PartImage>'
                 + _parttext(16 + _is, 0, w - 24 - _is, h, _ts, color, "%s", ["[COMPLICATION.TEXT]"], align="START"))
        long_ = _parttext(8, 0, w - 16, h, max(14, _ts - 6), color, "%s", ["[COMPLICATION.TEXT]"])
        mono = f'<PartImage x="{(w - _is)//2}" y="{(h - _is)//2}" width="{_is}" height="{_is}"><Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]"/></PartImage>'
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
            f'<Ellipse x="0" y="0" width="{w}" height="{h}"><Fill color="{_disc_col}"/></Ellipse></PartDraw>')
    _in = 3
    track = (f'<PartDraw x="{ox + _in}" y="{oy + _in}" width="{d - 2*_in}" height="{d - 2*_in}">'
             f'<Arc centerX="{(d - 2*_in)/2}" centerY="{(d - 2*_in)/2}" width="{d - 2*_in - _ring_th}" height="{d - 2*_in - _ring_th}" startAngle="0" endAngle="360"><Stroke color="{'#33' + _ring_col[3:] if len(_ring_col) == 9 else '#33FFFFFF'}" thickness="{_ring_th}" cap="ROUND"/></Arc></PartDraw>')
    progress = (f'<PartDraw x="{ox + _in}" y="{oy + _in}" width="{d - 2*_in}" height="{d - 2*_in}">'
                f'<Arc centerX="{(d - 2*_in)/2}" centerY="{(d - 2*_in)/2}" width="{d - 2*_in - _ring_th}" height="{d - 2*_in - _ring_th}" startAngle="0" endAngle="360">'
                f'<Transform target="endAngle" value="([COMPLICATION.RANGED_VALUE_VALUE] - [COMPLICATION.RANGED_VALUE_MIN]) * 360 / clamp([COMPLICATION.RANGED_VALUE_MAX] - [COMPLICATION.RANGED_VALUE_MIN], 1, 1000000)"/>'
                f'<Stroke color="{_ring_col}" thickness="{_ring_th}" cap="ROUND"/></Arc></PartDraw>')
    bg = track if style == "arc" else disc
    _frac = "([COMPLICATION.RANGED_VALUE_VALUE] - [COMPLICATION.RANGED_VALUE_MIN]) / clamp([COMPLICATION.RANGED_VALUE_MAX] - [COMPLICATION.RANGED_VALUE_MIN], 1, 1000000)"
    _ro = max(4, round(d * 10 / 92)); _ri = max(3, round(d * 7 / 92))
    _ind = (f'<Group name="ind" x="0" y="0" width="{w}" height="{h}" pivotX="0.5" pivotY="0.5"><Transform target="angle" value="{_frac} * 360"/>'
            f'<PartDraw x="{ox + d//2 - _ro}" y="{oy + _in}" width="{2*_ro}" height="{2*_ro}"><Ellipse x="0" y="0" width="{2*_ro}" height="{2*_ro}"><Fill color="#FF000000"/></Ellipse>'
            f'<Ellipse x="{_ro - _ri}" y="{_ro - _ri}" width="{2*_ri}" height="{2*_ri}"><Fill color="{_ring_col}"/></Ellipse></PartDraw></Group>')
    ts = max(18, min(46, round(d * 32 / 92)))
    if short_inner is not None:
        short = bg + short_inner
    elif bulb:
        # Ring-styled bulbs (stock ComplicationBulb arc, fill color-b):
        # the ring track always shows; the progress arc and its
        # sources only exist for ranged data, so a short-text value
        # leaves an empty track, never a fake full ring.
        short = disc + track + progress + (
            _parttext(0, oy + int(d * 0.24), w, int(d * 0.24), max(13, round(d * 20 / 92)), color, "%s", ["[COMPLICATION.TITLE]"])
            + _parttext(0, oy + int(d * 0.36), w, int(d * 0.40), ts, color, "%s", ["[COMPLICATION.TEXT]"])
            + f'<PartImage x="{ox + (d - max(16, round(d * 0.24)))//2}" y="{oy + int(d * 0.90) - max(16, round(d * 0.24))//2}" width="{max(16, round(d * 0.24))}" height="{max(16, round(d * 0.24))}"><Variant mode="AMBIENT" target="alpha" value="170"/><Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]"/></PartImage>')
    else:
        _is = max(16, round(d * 0.24))
        short = (disc
                 + _parttext(0, oy + int(d * 0.24), w, int(d * 0.24), max(13, round(d * 20 / 92)), color, "%s", ["[COMPLICATION.TITLE]"])
                 + _parttext(0, oy + int(d * 0.36), w, int(d * 0.40), ts, color, "%s", ["[COMPLICATION.TEXT]"])
                 + f'<PartImage x="{ox + (d - _is)//2}" y="{oy + int(d * 0.90) - _is//2}" width="{_is}" height="{_is}"><Variant mode="AMBIENT" target="alpha" value="170"/><Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]"/></PartImage>')
    long_bg = track  # LONG_TEXT carries the background arc, no disc
    long_ = (long_bg
             + _parttext(0, oy + int(d * 0.20), w, int(d * 0.24), max(13, round(d * 20 / 92)), color, "%s", ["[COMPLICATION.TITLE]"])
             + _parttext(0, oy + int(d * 0.44), w, int(d * 0.40), max(16, round(d * 26 / 92)), color, "%s", ["[COMPLICATION.TEXT]"]))
    _ms = int(d * 0.56); _mo = ox + (d - _ms)//2; _my = oy + (d - _ms)//2
    mono = disc + f'<PartImage x="{_mo}" y="{_my}" width="{_ms}" height="{_ms}"><Variant mode="AMBIENT" target="alpha" value="170"/><Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]"/></PartImage>'
    small = disc + f'<PartImage x="{_mo}" y="{_my}" width="{_ms}" height="{_ms}"><Variant mode="AMBIENT" target="alpha" value="170"/><Image resource="[COMPLICATION.SMALL_IMAGE]"/></PartImage>'
    _ps = int(d * 0.707); _po = ox + (d - _ps)//2; _py = oy + (d - _ps)//2
    photo = f'<PartImage x="{_po}" y="{_py}" width="{_ps}" height="{_ps}"><Image resource="[COMPLICATION.PHOTO_IMAGE]"/></PartImage>'
    _ranged_text = _parttext(0, oy + int(d * 0.36), w, int(d * 0.40), ts, color, "%s", ["[COMPLICATION.TEXT]"])
    ranged = track + progress + _ind + _ranged_text
    weighted = track + _ranged_text
    return (f'<Complication type="SHORT_TEXT">{short}</Complication><Complication type="LONG_TEXT">{long_}</Complication>'
            f'<Complication type="MONOCHROMATIC_IMAGE">{mono}</Complication><Complication type="SMALL_IMAGE">{small}</Complication>'
            f'<Complication type="PHOTO_IMAGE">{photo}</Complication><Complication type="RANGED_VALUE">{ranged}</Complication>'
            f'<Complication type="GOAL_PROGRESS">{ranged}</Complication><Complication type="WEIGHTED_ELEMENTS">{weighted}</Complication>')
def slot_elements(spec):
    global _CUR_BULB; _CUR_BULB = spec.get("bulb")
    out = []
    providers = {"hr": "EMPTY", "steps": "EMPTY", "weather": "EMPTY", "comp_hr": "EMPTY", "comp_steps": "EMPTY"}
    for i, slot in enumerate(spec.get("slots", [])):
        x, y, s, kind = slot[:4]
        _bulb = None
        if isinstance(spec.get("bulb"), tuple):
            _bd, _brings, _bth = spec["bulb"]
            _th = (11 if s < 100 else 13 if s < 125 else 17) if spec.get("dial") == "active" else _bth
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
            # TimeInTime top bulb (stock): value over provider glyph.
            inner = (_parttext(0, s//6, s, 44, 30 if s < 120 else 38, "#FFFFFFFF", "%s", ["[COMPLICATION.TEXT]"])
                     + f'<PartImage x="{s//2 - 14}" y="{s - 42}" width="28" height="28"><Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]"/></PartImage>')
            out.append(f'<ComplicationSlot slotId="{i}" x="{x}" y="{y}" width="{s}" height="{s}" supportedTypes="{ALL_SLOT_TYPES}"><DefaultProviderPolicy defaultSystemProvider="EMPTY" defaultSystemProviderType="SHORT_TEXT"/><BoundingOval x="0" y="0" width="{s}" height="{s}"/>{comp_types(s, s, "#FFFFFFFF", 26, short_inner=inner, style=spec.get("bulb_style", "stock"))}</ComplicationSlot>')
            continue
        if kind in ("comp_hr", "comp_steps", "hr", "steps"):
            # Adventure bulbs show value + provider icon together
            # (orig previews); keep them in one combined layout and keep
            # Adventure's flavour colour on the value text. Track's bulb
            # is the opposite order (stock: shoe glyph over the count).
            provider = providers[kind]
            tcol = "[CONFIGURATION.themeColor.0]" if spec.get("flavor") else "#FFFFFFFF"
            if spec.get("dial") == "track":
                inner = (f'<PartImage x="{s//2 - 14}" y="{s//6}" width="28" height="28"><Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]"/></PartImage>'
                         + _parttext(0, s//2 - 2, s, 44, 26, tcol, "%s", ["[COMPLICATION.TEXT]"]))
                out.append(f'<ComplicationSlot slotId="{i}" x="{x}" y="{y}" width="{s}" height="{s}" supportedTypes="{ALL_SLOT_TYPES}"><DefaultProviderPolicy defaultSystemProvider="EMPTY" defaultSystemProviderType="SHORT_TEXT"/><BoundingOval x="0" y="0" width="{s}" height="{s}"/>{comp_types(s, s, tcol, 26, short_inner=inner, style=spec.get("bulb_style", "stock"))}</ComplicationSlot>')
                continue
            inner = (_parttext(0, s//6, s, 52, 30 if s < 120 else 38, tcol, "%s", ["[COMPLICATION.TEXT]"])
                     + f'<PartImage x="{s//2 - 14}" y="{s - 42}" width="28" height="28"><Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]"/></PartImage>')
            out.append(f'<ComplicationSlot slotId="{i}" x="{x}" y="{y}" width="{s}" height="{s}" supportedTypes="{ALL_SLOT_TYPES}"><DefaultProviderPolicy defaultSystemProvider="{provider}" defaultSystemProviderType="SHORT_TEXT"/><BoundingOval x="0" y="0" width="{s}" height="{s}"/>{comp_types(s, s, tcol, 26, short_inner=inner, framed=spec.get("dial") in ("analog", "arcs"), style=spec.get("bulb_style", "stock"))}</ComplicationSlot>')
            continue
        if kind == "ring_hr":
            # Large Scale: value sits inside the static bg progress ring;
            # a real slot keeps the ring metaphor while letting the user
            # pick the provider (default stays heart rate).
            provider = "EMPTY"
            # Stock Large Scale: value centred in the ring, provider
            # icon (heart) below it -- not the generic icon-over-value.
            inner = (_parttext(0, s//2 - 36, s, 60, 44, "#FFFFFFFF", "%s", ["[COMPLICATION.TEXT]"])
                     + f'<PartImage x="{s//2 - 15}" y="{s - 56}" width="30" height="30"><Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]"/></PartImage>')
            out.append(f'<ComplicationSlot slotId="{i}" x="{x}" y="{y}" width="{s}" height="{s}" supportedTypes="{ALL_SLOT_TYPES}"><DefaultProviderPolicy defaultSystemProvider="{provider}" defaultSystemProviderType="SHORT_TEXT"/><BoundingOval x="0" y="0" width="{s}" height="{s}"/>{comp_types(s, s, "#FFFFFFFF", 40, short_inner=inner, ring_color="#FF80FDD5")}</ComplicationSlot>')
            continue
        if kind == "date_slot":
            # Editable date bubble (TimeInTime centre-right circle):
            # a real slot with a DATE default, not static text, so the
            # stock editor can reassign it like the other two bubbles.
            out.append(f'<ComplicationSlot slotId="{i}" x="{x}" y="{y}" width="{s}" height="{s}" supportedTypes="{ALL_SLOT_TYPES}"><DefaultProviderPolicy defaultSystemProvider="EMPTY" defaultSystemProviderType="SHORT_TEXT"/><BoundingOval x="0" y="0" width="{s}" height="{s}"/>{comp_types(s, s, style=spec.get("bulb_style", "stock"))}</ComplicationSlot>')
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
        out.append(f'<ComplicationSlot slotId="{i}" x="{x}" y="{y}" width="{s}" height="{s}" supportedTypes="{ALL_SLOT_TYPES}"><DefaultProviderPolicy defaultSystemProvider="{provider}" defaultSystemProviderType="SHORT_TEXT"/><BoundingOval x="0" y="0" width="{s}" height="{s}"/>{comp_types(s, s, style=spec.get("bulb_style", "stock"), bulb=_bulb if spec.get("dial") in ("active", "corsa") else None)}</ComplicationSlot>')
    return "".join(out)
DATEWIN = {"pilot": (342, 205, 61, 41), "pilot_bold": (342, 205, 61, 41), "analog_bold": (328, 200, 81, 53), "field": (140, 255, 170, 50)}  # pilot/pilotbold: jrd.b/jrl.b RectF(145.83,87.5,171.83,105); analogbold: ixm.b RectF(139.93,85.2,174.37,107.72); x2.34375
def datewin_slot(slug):
    # Stock 3-o'clock / Field date windows show one centred date value.
    # The generic icon-over-value layout shrinks and offsets that value
    # in a ~50px-high box on device, so date windows get text-only
    # SHORT_TEXT, title-over-text LONG_TEXT and centred image types.
    x, y, w, h = DATEWIN[slug]
    color = "#FFD1ABE3" if slug == "field" else "[CONFIGURATION.themeColor.1]" if slug == "analog_bold" else "#FFFFFFFF"
    ts = 24 if h >= 50 else 22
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
def digit_part(x, y, w, h, size, color, expr):
    return _parttext(x, y, w, h, size, color, "%d", [expr])
def quad_elements(x, y, w, h, size, colors):
    dw, dh = w // 2, h // 2
    # Each digit's PartText box must hold the font metrics
    # (~1.21*size tall, ~0.55*size wide): the old dw x dh box
    # (e.g. 170x160 for size 245) clipped the glyph top/bottom on
    # device even though the PIL preview ignores box bounds. Give
    # every digit a metrics-sized box centred on its quadrant;
    # boxes overlap, glyphs do not.
    _bw, _bh = int(size * 0.95), int(size * 1.28)
    _orig_digit_part = digit_part
    def _cell(cx, cy, col, expr):
        return _orig_digit_part(cx - _bw//2, cy - _bh//2, _bw, _bh, size, col, expr)
    try:
        globals()["digit_part"] = lambda px, py, pw, ph, psz, col, expr: _cell(px + pw//2, py + ph//2, col, expr)
        return _quad_body(x, y, w, h, size, colors, dw, dh)
    finally:
        globals()["digit_part"] = _orig_digit_part
def _quad_body(x, y, w, h, size, colors, dw, dh):
    minutes = (digit_part(x, y + dh, dw, dh, size, colors[2], "floor([MINUTE]/10)")
               + digit_part(x + dw, y + dh, dw, dh, size, colors[3], "[MINUTE]%10"))
    ht12 = digit_part(x, y, dw, dh, size, colors[0], "floor([HOUR_1_12]/10)")
    ht12 = (f'<Condition><Expressions><Expression name="ht">[HOUR_1_12] &gt;= 10</Expression></Expressions>'
            f'<Compare expression="ht">{ht12}</Compare></Condition>')
    quad12 = ht12 + digit_part(x + dw, y, dw, dh, size, colors[1], "[HOUR_1_12]%10") + minutes
    quad24 = (digit_part(x, y, dw, dh, size, colors[0], "floor([HOUR_0_23]/10)")
              + digit_part(x + dw, y, dw, dh, size, colors[1], "[HOUR_0_23]%10") + minutes)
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
        return _row(100, 56 if len(word) > 8 else 75, _HC, word, "START")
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
            body = _row(185, 75, _MC, "Oh", "START") + _row(269, 75, _MC, "Clock", "END")
        elif v < 10:
            body = _row(185, 75, _MC, "Oh", "START") + _row(269, 75, _MC, ["Zero","One","Two","Three","Four","Five","Six","Seven","Eight","Nine"][v], "END")
        elif v < 20 or v % 10 == 0:
            _w = _minute_word(v)
            body = _row(227, 56 if len(_w) > 8 else 75, _MC, _w, "END")
        else:
            body = (_row(185, 75, _MC, _tens[v // 10], "START")
                    + _row(269, 75, _MC, ["Zero","One","Two","Three","Four","Five","Six","Seven","Eight","Nine"][v % 10], "END"))
        comps += f'<Compare expression="m{v}">{body}</Compare>'
    out.append(f'<Condition><Expressions>{exprs}</Expressions>{comps}</Condition>')
    return "".join(out)
def _layout_wrap(body, name, value):
    # ComplicationSlot is only valid as a direct Scene child, so
    # per-layout slot alternatives swap the slot *content* on the
    # layout configuration instead of moving the slot itself.
    return (f'<Condition><Expressions><Expression name="{name}">[CONFIGURATION.layout.0] == \'{value}\'</Expression></Expressions>'
            f'<Compare expression="{name}">{body}</Compare></Condition>')
def _track_body(cx, cy, aw, ah, sw):
    # One perimeter tracker (jtl): track arc, progress arc with a
    # Transform-driven endAngle, rotating indicator Group and the
    # value text. Geometry is slot-local: (cx, cy) is the arc centre,
    # aw/ah the centreline size, sw the sweep in degrees.
    _A0, _A1 = 13.263, f"{13.263 + sw:.3f}"
    _frac = "([COMPLICATION.RANGED_VALUE_VALUE] - [COMPLICATION.RANGED_VALUE_MIN]) / clamp([COMPLICATION.RANGED_VALUE_MAX] - [COMPLICATION.RANGED_VALUE_MIN], 1, 1000000)"
    _track = (f'<PartDraw x="0" y="0" width="450" height="450"><Arc centerX="{cx}" centerY="{cy}" width="{aw}" height="{ah}" startAngle="{_A0}" endAngle="{_A1}"><Stroke color="#FF84848A" thickness="22" cap="ROUND"/></Arc></PartDraw>')
    _prog = (f'<PartDraw x="0" y="0" width="450" height="450"><Arc centerX="{cx}" centerY="{cy}" width="{aw}" height="{ah}" startAngle="{_A0}" endAngle="{_A1}">'
             f'<Transform target="endAngle" value="{_A0} + {_frac} * {sw}"/><Stroke color="#FFBDBDC5" thickness="22" cap="ROUND"/></Arc></PartDraw>')
    _ind = (f'<Group name="trackInd" x="0" y="0" width="450" height="450" pivotX="0.5" pivotY="0.5"><Transform target="angle" value="{_A0} + {_frac} * {sw}"/>'
            f'<PartDraw x="{cx - 8}" y="{cy - ah // 2 - 8}" width="17" height="17"><Ellipse x="0" y="0" width="17" height="17"><Fill color="#FF000000"/></Ellipse>'
            f'<Ellipse x="4" y="4" width="8" height="8"><Fill color="#FFFFFFFF"/></Ellipse></PartDraw></Group>')
    _txt = _parttext(cx - 45, 94 if cy == 225 else 60, 91, 36, 28, "#FFFFFFFF", "%s", ["[COMPLICATION.TEXT]"])
    return _track + _prog + _ind + _txt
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
    return _track_slot("trackArc", 225, 225, 428, 428, "stacked")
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
        if len(_m) > 1: _parts.append(f'<Complication type="{_t}">' + _m[1].split('</Complication>')[0] + '</Complication>')
    return (f'<ComplicationSlot slotId="0" x="117" y="38" width="220" height="33" supportedTypes="{" ".join(_keep)}">'
            f'<DefaultProviderPolicy defaultSystemProvider="EMPTY" defaultSystemProviderType="SHORT_TEXT"/>'
            f'<BoundingBox x="0" y="0" width="220" height="33"/>{"".join(_parts)}</ComplicationSlot>')
ARC_SLOTS = {
    # slug: (outer size, stroke thickness, progress colour) on the 450 canvas,
    # scaled from the stock ComplicationArc geometry (start 15, sweep 60
    # per quadrant, quadrants at 0/90/180/270 with 0 at 12 o'clock).
    "modular": (420, 11, ["#FF66E58A", "#FFFF6E6E", "#FF66E58A", "#FFFFC46B"]), "active": (416, 13, "#FFF082B4"),
    "bold_utility": (414, 18, "#FF8A9AFF"), "concentric": (355, 4, "#FF9DA8B2"), "corsa": (434, 11, "#FFB6D7FC"),
}
def _arc_circ(size, mid, sweep, font, color, expr):
    # Stock ComplicationArc textArc: r = 50% - 6 of the container,
    # bottom quadrants flipped (text runs counter-clockwise).
    flip = 90 < mid < 270
    a0, a1 = (mid + sweep // 2, mid - sweep // 2) if flip else (mid - sweep // 2, mid + sweep // 2)
    direction = "COUNTER_CLOCKWISE" if flip else "CLOCKWISE"
    return (f'<PartText x="0" y="0" width="{size}" height="{size}"><TextCircular centerX="{size/2}" centerY="{size/2}" width="{size - 12}" height="{size - 12}" '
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
        _ats = 24 if slug == "bold_utility" else 22 if slug == "modular" else 20
        _acol = "#FFE8C3A0" if slug == "concentric" else "#FFFFFFFF"
        _r = (size - thick) / 2; _a0 = math.radians(start)
        _icon = (f'<PartImage x="{int(size/2 + _r * math.sin(_a0) - 12)}" y="{int(size/2 - _r * math.cos(_a0) - 12)}" width="24" height="24">'
                 f'<Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]"/></PartImage>')
        ranged = (f'<PartDraw x="0" y="0" width="{size}" height="{size}">'
                  f'<Arc centerX="{size/2}" centerY="{size/2}" width="{size-thick}" height="{size-thick}" startAngle="{start}" endAngle="{end}"><Stroke color="#33FFFFFF" thickness="{thick}" cap="ROUND"/></Arc>'
                  f'<Arc centerX="{size/2}" centerY="{size/2}" width="{size-thick}" height="{size-thick}" startAngle="{start}" endAngle="{end}">'
                  f'<Transform target="endAngle" value="{start} + ([COMPLICATION.RANGED_VALUE_VALUE] - [COMPLICATION.RANGED_VALUE_MIN]) * {sweep} / clamp([COMPLICATION.RANGED_VALUE_MAX] - [COMPLICATION.RANGED_VALUE_MIN], 1, 1000000)"/>'
                  f'<Stroke color="{_cols[q]}" thickness="{thick}" cap="ROUND"/></Arc></PartDraw>'
                  + (f'<Group name="arcind{q}" x="0" y="0" width="{size}" height="{size}" pivotX="0.5" pivotY="0.5"><Transform target="angle" value="{start} + ([COMPLICATION.RANGED_VALUE_VALUE] - [COMPLICATION.RANGED_VALUE_MIN]) * {sweep} / clamp([COMPLICATION.RANGED_VALUE_MAX] - [COMPLICATION.RANGED_VALUE_MIN], 1, 1000000)"/>'
                     f'<PartDraw x="{size//2 - 10}" y="0" width="20" height="20"><Ellipse x="0" y="0" width="20" height="20"><Fill color="#FF000000"/></Ellipse><Ellipse x="3" y="3" width="14" height="14"><Fill color="{_cols[q]}"/></Ellipse></PartDraw></Group>')
                  + _arc_circ(size, mid, sweep, _ats, _acol, "[COMPLICATION.TEXT]"))
        short = _arc_circ(size, mid, sweep, _ats, _acol, "[COMPLICATION.TEXT]") + _icon
        long_ = _arc_circ(size, mid, sweep, _ats - 2, _acol, "[COMPLICATION.TITLE]")
        out.append(f'<ComplicationSlot slotId="arc{q}" x="{x0}" y="{x0}" width="{size}" height="{size}" supportedTypes="RANGED_VALUE SHORT_TEXT LONG_TEXT GOAL_PROGRESS">'
                   f'<DefaultProviderPolicy defaultSystemProvider="EMPTY" defaultSystemProviderType="RANGED_VALUE"/>'
                   f'<BoundingArc centerX="{size/2}" centerY="{size/2}" width="{size}" height="{size}" thickness="{thick}" startAngle="{start}" endAngle="{end}"/>'
                   f'<Complication type="RANGED_VALUE">{ranged}</Complication><Complication type="SHORT_TEXT">{short}</Complication><Complication type="LONG_TEXT">{long_}</Complication><Complication type="GOAL_PROGRESS">{ranged}</Complication></ComplicationSlot>')
    return "".join(out)
def box_slot(slot_id, x, y, w, h, provider, color="#FFFFFFFF", bulb=None):
    global _CUR_BULB; _prev = _CUR_BULB; _CUR_BULB = bulb
    try: _types = comp_types(w, h, color, 22)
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
    short = _parttext(45, 198, 84, 34, 22, "#FFFFFFFF", "%s", ["[COMPLICATION.TEXT]"])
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
        tx = int(225 + 202 * math.cos(a) - 42); ty = int(225 + 202 * math.sin(a) - 17)
        txt = _parttext(tx, ty, 84, 34, 20, "#FFFFFFFF", "%s", ["[COMPLICATION.TEXT]"], angle=mid if mid <= 90 or mid >= 270 else mid - 180)
        track = (f'<PartDraw x="0" y="0" width="430" height="430"><Arc centerX="215" centerY="215" width="414" height="414" startAngle="{start}" endAngle="{end}"><Stroke color="#386672" thickness="5" cap="ROUND"/></Arc></PartDraw>')
        _prog = (f'<PartDraw x="0" y="0" width="430" height="430"><Arc centerX="215" centerY="215" width="414" height="414" startAngle="{start}" endAngle="{end}"><Stroke color="#386672" thickness="5" cap="ROUND"/></Arc>'
                 f'<Arc centerX="215" centerY="215" width="414" height="414" startAngle="{start}" endAngle="{end}"><Transform target="endAngle" value="{start} + ([COMPLICATION.RANGED_VALUE_VALUE] - [COMPLICATION.RANGED_VALUE_MIN]) * {end-start} / clamp([COMPLICATION.RANGED_VALUE_MAX] - [COMPLICATION.RANGED_VALUE_MIN], 1, 1000000)"/><Stroke color="#FFB0E8EC" thickness="5" cap="ROUND"/></Arc></PartDraw>')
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
    for gname, expr, radius, size, col in [("secRing", "[SECOND] * 6", 195, 20, "#FFD2CDC3"), ("minRing", "[MINUTE] * 6 + [SECOND] / 10", 122, 20, "#FFAAA59B")]:
        parts = []
        for h in range(12):
            val = h * 5
            a = math.radians(val * 6 - 90)
            cx = 225 + radius * math.cos(a); cy = 225 + radius * math.sin(a)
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
            '<PartText x="131" y="137" width="188" height="47" pivotX="0.5" pivotY="0.5" angle="270"><Text align="CENTER">'
            '<Font family="facefont" size="38" weight="BOLD" color="#FF14141E"><Template><![CDATA[%s %s]]><Parameter expression="[MONTH_S]"/><Parameter expression="[DAY_Z]"/></Template></Font></Text></PartText></Group>')
    minute = ('<Group id="minuteHandText" name="minuteHandText" x="0" y="0" width="450" height="450" pivotX="0.5" pivotY="0.5"><Variant mode="AMBIENT" target="alpha" value="0"/><Transform target="angle" value="[MINUTE_ANGLE]"/>'
              '<PartText x="115" y="107" width="220" height="47" pivotX="0.5" pivotY="0.5" angle="270"><Text align="CENTER">'
              '<Font family="facefont" size="38" weight="BOLD" color="#FFFFFFFF"><Template><![CDATA[%s]]><Parameter expression="[DAY_OF_WEEK_S]"/></Template></Font></Text></PartText></Group>')
    # Second-hand tail rect (jrz case2: 22x8 at q-22 -> 52x19 tail) and
    # centre circles (jrz case3/5: r8 black disc -> d38, r3 ring).
    sectail = ('<Group id="secTail" name="secTail" x="0" y="0" width="450" height="450" pivotX="0.5" pivotY="0.5"><Variant mode="AMBIENT" target="alpha" value="0"/><Transform target="angle" value="[SECOND] * 6"/>'
               '<PartDraw x="216" y="225" width="19" height="52"><Rectangle x="0" y="0" width="19" height="52"><Fill color="#FFFD7272"/></Rectangle></PartDraw></Group>')
    centre = ('<PartDraw x="206" y="206" width="38" height="38"><Ellipse x="0" y="0" width="38" height="38"><Fill color="#FF000000"/></Ellipse><Ellipse x="15" y="15" width="8" height="8"><Fill color="#FFFD7272"/></Ellipse></PartDraw>')
    # AOD-lite digital time (ipf case16 via hru.p: RectF(21.66,71,
    # 170.34,121) size50 white centred -> 51,166,349x117 @117).
    aod = ('<Group name="rotationAod" x="0" y="0" width="450" height="450" alpha="0"><Variant mode="AMBIENT" target="alpha" value="255"/>'
           + dclock("hh:mm", 51, 166, 349, 117, 117, "#FFFFFFFF", weight="LIGHT") + '</Group>')
    return hour + minute + sectail + centre + aod
def subdial_hand(cx, cy, expr):
    # Live subdial needle (Koru hand_subdial 12x66): PartImage supports
    # Transform/Variant/pivot per AbstractPartType in the v4 XSD.
    # Needle reaches ~46px from the pin: stock subdial needles stop
    # well inside the 60px-radius subdial rim, not at its edge.
    return (f'<PartImage x="{cx - 5}" y="{cy - 56}" width="11" height="62" pivotX="0.5" pivotY="{56/62:.5f}"><Variant mode="AMBIENT" target="alpha" value="160"/>'
            f'<Transform target="angle" value="{expr}"/><Image resource="subdial_hand"/></PartImage>')
def subdial_hand_png():
    from PIL import Image, ImageDraw
    img = Image.new("RGBA", (36, 198), (0, 0, 0, 0)); d = ImageDraw.Draw(img)
    d.rounded_rectangle([9, 6, 27, 192], radius=9, fill=(200, 230, 80, 255))
    return _png_bytes(img.resize((11, 62)))
def sec_ring_png():
    from PIL import Image, ImageDraw
    img = Image.new("RGBA", (120, 120), (0, 0, 0, 0)); d = ImageDraw.Draw(img)
    for m in range(60):
        a = math.radians(m * 6 - 90); r0, r1 = (50, 58) if m % 5 == 0 else (54, 58)
        d.line([60 + r0 * math.cos(a), 60 + r0 * math.sin(a), 60 + r1 * math.cos(a), 60 + r1 * math.sin(a)], fill=(197, 202, 233, 255), width=2)
    return _png_bytes(img)
def hour_disc_png():
    # Corsa hours-ring disc (130px @480 -> 122px): numerals 1-12 on a
    # transparent disc; live rotation comes from the PartImage
    # Transform in watchface(), so numerals are drawn at angle 0.
    from PIL import Image, ImageDraw
    img = Image.new("RGBA", (122, 122), (0, 0, 0, 0)); d = ImageDraw.Draw(img)
    d.ellipse([3, 3, 119, 119], outline=(182, 215, 252, 255), width=3)
    for h in range(1, 13):
        a = math.radians(h * 30 - 90); x, y = 61 + 44 * math.cos(a), 61 + 44 * math.sin(a)
        _center_text(d, (x, y), str(h), _font(20), (232, 234, 237, 255))
    return _png_bytes(img)
def sec_bezel_png():
    # Corsa SweepSecondHand bezel (rushhour main.css digits-00..58):
    # second numerals every 2s at the rim; the PartImage Transform
    # rotates the whole bezel with the second hand (stock max-angle
    # -360, hence the counter-rotation in watchface()).
    from PIL import Image, ImageDraw
    img = Image.new("RGBA", (450, 450), (0, 0, 0, 0)); d = ImageDraw.Draw(img)
    for s in range(0, 60, 2):
        a = math.radians(s * 6 - 90); x, y = 225 + 199 * math.cos(a), 225 + 199 * math.sin(a)
        _center_text(d, (x, y), f"{s:02d}", _font(16), (157, 168, 178, 255))
    return _png_bytes(img)
def digit_bitmap(v):
    # Colourform stock digits are glossy rainbow blobs; a WFF Font is
    # single-colour, so the digits ship as own PIL bitmaps (repo
    # facefont glyph used as the mask) selected by digit Condition.
    from PIL import Image, ImageDraw
    Wd, Hd = 149, 188  # Banana digit image 159x200 @480 -> 450 (bananafonts/symbols/digital_clock.defs)
    tile = Image.new("RGBA", (Wd, Hd), (0,0,0,0)); td = ImageDraw.Draw(tile)
    _center_text(td, (Wd/2, Hd/2), str(v), _font(176), (255,255,255,255))
    alpha = tile.split()[3]
    grad = Image.new("RGBA", (Wd, Hd), (0,0,0,0)); gd = grad.load()
    for yy in range(Hd):
        t = yy / max(Hd-1,1)
        # red/orange -> green -> cyan -> purple (stock rainbow)
        stops = [(0.0,(242,80,60)),(0.35,(250,180,60)),(0.55,(168,224,99)),(0.78,(126,211,232)),(1.0,(179,157,219))]
        for i in range(len(stops)-1):
            if stops[i][0] <= t <= stops[i+1][0]:
                f = (t-stops[i][0])/(stops[i+1][0]-stops[i][0]); c0,c1 = stops[i][1],stops[i+1][1]
                col = tuple(int(c0[k]+(c1[k]-c0[k])*f) for k in range(3)); break
        else: col = stops[-1][1]
        for xx in range(Wd): gd[xx,yy] = (*col,255)
    grad.putalpha(alpha)
    gloss = Image.new("RGBA", (Wd, Hd), (0,0,0,0)); gl = ImageDraw.Draw(gloss)
    gl.ellipse([Wd*0.18, Hd*0.08, Wd*0.42, Hd*0.42], fill=(255,255,255,110))
    gl.ellipse([Wd*0.55, Hd*0.55, Wd*0.68, Hd*0.72], fill=(255,255,255,70))
    gloss.putalpha(Image.composite(gloss.split()[3], Image.new("L",(Wd,Hd),0), alpha))
    grad.alpha_composite(gloss)
    return _png_bytes(grad)
def colorform_elements():
    # Four digit positions; hour-tens blank in 12h when hour < 10,
    # mirroring quad_elements() but with bitmap digits.
    pos = [(76,38),(225,38),(76,225),(225,225)]  # hour digits bottom-anchored at centre, minute digits top-anchored (digital_clock.defs)
    def digits(x,y,expr,blank_lt10=False):
        out=[]
        for v in range(10):
            img=f'<PartImage x="{x}" y="{y}" width="149" height="188"><Image resource="digit_{v}"/></PartImage>'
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

def audit_extras(slug):
    # Group D animation/element audit (stock sources in SPEC comments):
    # time/accelerometer-driven live elements that a static bg.png
    # cannot express. All Transforms use WFF sources ([SECOND],
    # [MILLISECOND], [ACCELEROMETER_X/Y]); Groups rotate about centre.
    if slug == "abstract":
        # Stock frame (jsu case19 -> jsu11/12/13: clock-bound + circular
        # frame, r58 on 192 grid) is in bg; a live orbiting marker
        # (second-hand centre dot jsu case4, r1.2) rides the rim.
        return ('<Group name="abstractOrbit" x="0" y="0" width="450" height="450" pivotX="0.5" pivotY="0.5">'
                '<Transform target="angle" value="[SECOND] * 6 + [MILLISECOND] * 0.006"/>'
                '<PartDraw x="217" y="18" width="16" height="16"><Ellipse x="0" y="0" width="16" height="16"><Fill color="#FFD7AEFB"/></Ellipse></PartDraw></Group>')
    if slug == "shapes":
        # Lottie res/pt.json: 12 markers, 60fps/3599f loop; each marker
        # rotates/pulses in sequence (layer rotations at f275,868,1158,
        # 1461,1739,2079,2389,2661,2995,3266...). Approximate per-marker
        # timing with a time-driven rotation offset by marker index;
        # shapes are redrawn live over the identical bg markers.
        markers = [(225,23,"#FFC4C4C4"),(324,53,"#FF1E8E3E"),(403,122,"#FFFDD763"),(428,225,"#FFC5221F"),(395,327,"#FF82A9E8"),(324,401,"#FF9342E6"),(225,428,"#FFC4C4C4"),(126,397,"#FF81C995"),(47,328,"#FFF29900"),(24,225,"#FFF28B82"),(50,121,"#FF1A73E8"),(123,50,"#FFC58AF9")]
        out = []
        for i,(x,y,col) in enumerate(markers):
            out.append(f'<Group name="shapeMarker{i}" x="{x-14}" y="{y-14}" width="28" height="28" pivotX="0.5" pivotY="0.5">'
                       f'<Transform target="angle" value="[SECOND] * 6 + {i*30} + [MILLISECOND] * 0.006"/>'
                       f'<PartDraw x="4" y="4" width="20" height="20"><Ellipse x="0" y="0" width="20" height="20"><Fill color="{col}"/></Ellipse></PartDraw></Group>')
        return "".join(out)
    if slug == "ink":
        # TidalPool (jrp case9): anim_page_0..9, Duration 7000ms cycle.
        # WFF has no frame player; swap 10 own pool-overlay frames by
        # second (1s/frame approximation of the 0.7s stock cadence).
        out = []
        for i in range(10):
            img = f'<PartImage x="0" y="0" width="450" height="450"><Variant mode="AMBIENT" target="alpha" value="60"/><Image resource="ink_anim_{i}"/></PartImage>'
            out.append(f'<Condition><Expressions><Expression name="inkf{i}">[SECOND] % 10 == {i}</Expression></Expressions><Compare expression="inkf{i}">{img}</Compare></Condition>')
        return "".join(out)
    if slug == "weave":
        # Tubes pills (pills.defs + IMUDataHandler tilt -26.6deg/11deg,
        # momentum): pills in bg are the rest state; live pills shift
        # and re-light with tilt. Six representative pills (of 317)
        # carry accelerometer Transforms; colour change is expressed
        # as alpha (WFF has no dynamic fill source for PartDraw).
        out = []
        for i,(x,y) in enumerate([(94,230),(225,271),(330,208),(120,182),(272,237),(178,213)]):
            f = 2 + i
            out.append(f'<Group name="weavePill{i}" x="{x}" y="{y}" width="26" height="10" pivotX="0.5" pivotY="0.5">'
                       f'<Transform target="x" value="[ACCELEROMETER_X] * {f}"/><Transform target="y" value="[ACCELEROMETER_Y] * {f}"/>'
                       f'<Transform target="angle" value="[ACCELEROMETER_X] * 3"/>'
                       f'<PartDraw x="0" y="0" width="26" height="10"><RoundRectangle x="0" y="0" width="26" height="10" cornerRadiusX="5" cornerRadiusY="5"><Fill color="#FFC6FF00"/></RoundRectangle></PartDraw></Group>')
        return "".join(out)
    if slug == "arts_culture":
        # ArtworkMoreInfo (artwork_moreinfo.defs): back/send icons at
        # 17%/83% y50% (456 grid -> 76/373,225), summary/title blocks
        # below the artwork and creator arc. No WFF artwork-metadata
        # source exists, so icons + info containers are drawn live;
        # text stays the date/clock the face already carries.
        icon = lambda x, glyph: (f'<PartDraw x="{x-30}" y="195" width="60" height="60"><Ellipse x="0" y="0" width="60" height="60"><Fill color="#33FFFFFF"/></Ellipse></PartDraw>'
                                 + _parttext(x-30, 203, 60, 44, 30, "#FFFFFFFF", glyph, []))
        return (icon(76, "&lt;") + icon(373, "&gt;")
                + _parttext(125, 392, 200, 26, 18, "#FFE8EAED", "%s", ["[DAY_OF_WEEK_S]"])
                + '<PartDraw x="165" y="420" width="120" height="4"><Rectangle x="0" y="0" width="120" height="4"><Fill color="#FF6E7C5E"/></Rectangle></PartDraw>')
    if slug == "curry":
        # Rim segments (bg) are the stock dial arcs; a live salmon
        # segment sweeps the rim once per minute over them.
        return ('<Group name="curryRimSweep" x="0" y="0" width="450" height="450" pivotX="0.5" pivotY="0.5">'
                '<Transform target="angle" value="[SECOND] * 6 + [MILLISECOND] * 0.006"/>'
                '<PartDraw x="7" y="7" width="436" height="436"><Arc centerX="218" centerY="218" width="407" height="407" startAngle="285" endAngle="315"><Stroke color="#FFF0795A" thickness="15" cap="ROUND"/></Arc></PartDraw></Group>')
    return ""

def ink_frame_png(idx):
    # Own transparent pool-wisp overlay for Ink frame idx (of 10):
    # wisps rotated idx*36deg about centre, blurred like bg pool.
    from PIL import Image, ImageDraw, ImageFilter
    import random as _r
    img = Image.new("RGBA", (450,450), (0,0,0,0)); d = ImageDraw.Draw(img)
    rnd = _r.Random(100 + idx)
    base = idx * 0.628
    for _i in range(28):
        a = base + rnd.uniform(-0.5, 2.4); rr = rnd.uniform(35, 150)
        cx, cy = 225 + rr*math.cos(a)*0.92, 225 + rr*math.sin(a)*0.76
        w, h = rnd.uniform(26,90), rnd.uniform(9,26)
        d.ellipse([cx-w,cy-h,cx+w,cy+h], fill=(190,190,205,rnd.randint(20,52)))
    img = img.filter(ImageFilter.GaussianBlur(11))
    return _png_bytes(img)

def watchface(slug, digital_face, accent):
    spec = SPEC[slug]
    _amb = '<Variant mode="AMBIENT" target="alpha" value="150"/>' if spec.get("ambient_dim") else ""
    if spec.get("flavor_opts") and spec.get("dial_accent"):
        scene = (f'<PartImage x="0" y="0" width="450" height="450">{_amb}<Image resource="dial_base"/></PartImage>'
                 f'<PartImage x="0" y="0" width="450" height="450" tintColor="[CONFIGURATION.themeColor.0]">{_amb}<Image resource="dial"/></PartImage>')
    elif slug == "arts_culture":
        scene = '<PartImage x="0" y="0" width="450" height="450"><Variant mode="AMBIENT" target="alpha" value="110"/><Image resource="bg"/></PartImage>'
    else:
        scene = f'<PartImage x="0" y="0" width="450" height="450">{_amb}<Image resource="bg"/></PartImage>'
    scene += slot_elements(spec)
    if slug == "arts_culture": scene += quad_arc_slots("artsArc", "#FFFFFFFF")
    if slug == "colorform": scene += quad_arc_slots("bananaArc", "#FFFFFFFF")
    if slug == "analog_arcs":
        scene += arcs_outer_slots()
    if spec.get("arc_slot"):
        scene += arcs_arc_slot()
    if slug in ARC_SLOTS: scene += arc_slots(slug)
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
        scene += ('<PartDraw x="272" y="194" width="164" height="64"><Rectangle x="0" y="0" width="164" height="64">'
                  '<Fill color="#FF000000"/></Rectangle></PartDraw>')
    if slug in ("bedtime", "downtime", "school"):
        _mode = {"bedtime": ("BEDTIME", 148, 32), "downtime": ("DOWNTIME MODE", 131, 28), "school": ("SCHOOL MODE", 131, 28)}[slug]
        _txt, _rad, _sz = _mode
        _total = len(_txt) * _sz * 0.88  # stock letter-spacing widens the arc vs Fredoka advance
        _step = math.degrees(_total / _rad) / max(len(_txt), 1)
        for _i, _ch in enumerate(_txt):
            if _ch == " ": continue
            _a_deg = (_i - (len(_txt) - 1) / 2) * _step
            _a = math.radians(_a_deg)
            _x = int(225 + _rad * math.sin(_a) - 18); _y = int(225 - _rad * math.cos(_a) - 20)
            scene += _parttext(_x, _y, 36, 40, _sz, "[CONFIGURATION.themeColor.0]", _ch, [], angle=int(round(_a_deg)))
    clocks = ""
    if slug == "colorform":
        clocks = colorform_elements()
    for el in spec.get("digital", []):
        if slug in ("reveal", "colorform"): continue
        clocks += quad_elements(*el[1:]) if el[0] == "quad" else dclock(*el, ambient=slug in ("adventure", "vista", "large_scale", "track", "concentric", "weave", "modular", "bold_utility", "expedition", "chronograph", "bedtime", "downtime", "school"), width="EXTRA_CONDENSED" if slug == "weave" else None)
    if slug == "create":
        stacked = clocks + (_parttext(23, 188, 76, 30, 26, "#FFFCEC96", "%s", ["[MONTH_S]"])
                            + _parttext(23, 214, 76, 30, 26, "#FFFCEC96", "%s", ["[DAY_Z]"])
                            + _parttext(358, 201, 76, 30, 26, "#FFFCEC96", "%s", ["[DAY_OF_WEEK_S]"]))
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
        scene += (f'<ComplicationSlot slotId="createBulb" x="170" y="170" width="110" height="110" supportedTypes="{ALL_SLOT_TYPES}">'
                  f'<DefaultProviderPolicy defaultSystemProvider="EMPTY" defaultSystemProviderType="SHORT_TEXT"/>'
                  f'<BoundingOval x="0" y="0" width="110" height="110"/>{comp_types(110, 110, "#FFFCEC96", 26)}</ComplicationSlot>')
        scene += (f'<ListConfiguration id="layout"><ListOption id="stacked"><Group name="createStacked" x="0" y="0" width="450" height="450">{stacked}</Group></ListOption>'
                  f'<ListOption id="horizontal"><Group name="createHorizontal" x="0" y="0" width="450" height="450">{horiz}</Group></ListOption></ListConfiguration>')
    elif slug == "modular":
        # Stock Modular layouts (Koru modular/main.css): default =
        # horizontal clock + 3 bulbs + 4 arcs (already in scene);
        # linear = split hour/minute digits + ticking seconds pill.
        # Bulb/arc slots are shared (WFF 8-slot cap); in linear the
        # bulbs stay at their default positions.
        _lin = (dclock("hh", 53, 111, 165, 103, 120, "#FFFFFFFF", ambient=True)
                + dclock("mm", 53, 214, 165, 103, 120, "#FFFFFFFF", ambient=True)
                + '<PartDraw x="178" y="353" width="94" height="64"><RoundRectangle x="0" y="0" width="94" height="64" cornerRadiusX="32" cornerRadiusY="32"><Fill color="#FF3C3C42"/></RoundRectangle></PartDraw>'
                + _parttext(178, 353, 94, 64, 41, "#FFFFFFFF", "%s", ["[SECOND_Z]"], ambient=0))
        scene += (f'<ListConfiguration id="layout"><ListOption id="default"><Group name="modularDefault" x="0" y="0" width="450" height="450">{clocks}</Group></ListOption>'
                  f'<ListOption id="linear"><Group name="modularLinear" x="0" y="0" width="450" height="450">{_lin}</Group></ListOption></ListConfiguration>')
    elif slug == "weave":
        _horiz = dclock("hh:mm", 25, 140, 400, 169, 140, "#FFC6FF00")
        scene += (f'<ListConfiguration id="layout"><ListOption id="digital"><Group name="weaveDigital" x="0" y="0" width="450" height="450">{clocks}</Group></ListOption>'
                  f'<ListOption id="horizontal"><Group name="weaveHorizontal" x="0" y="0" width="450" height="450">{_horiz}</Group></ListOption>'
                  f'<ListOption id="analog"><Group name="weaveAnalog" x="0" y="0" width="450" height="450">{analogclock(spec)}</Group></ListOption></ListConfiguration>')
    elif slug == "colorform":
        # BananaFonts layouts (bananafonts main.view): stacked digits
        # (existing quad bitmaps) + horizontal HH:MM row with
        # month-date above (horizontal_layout.defs, main.css:236-244).
        _horiz = (dclock("hh:mm", 21, 140, 408, 169, 150, "#FFF2994A")
                  + _parttext(150, 83, 150, 36, 34, "#FFF2994A", "%s %s", ["[MONTH_S]", "[DAY_Z]"]))
        scene += (f'<ListConfiguration id="layout"><ListOption id="stacked"><Group name="colorformStacked" x="0" y="0" width="450" height="450">{clocks}</Group></ListOption>'
                  f'<ListOption id="horizontal"><Group name="colorformHorizontal" x="0" y="0" width="450" height="450">{_horiz}</Group></ListOption></ListConfiguration>')
    elif slug == "arts_culture":
        # Diagonal digit arc (stock): four single digits rotated along a
        # falling diagonal, pale green -> pale blue. TimeText/PartText
        # angle is in the v4 XSD (clock/timeText.xsd, abstractPartType);
        # hour-tens is conditional like the quad faces.
        _ad = []
        _ht = digit_part(262, 14, 62, 72, 51, "#FFCDE8A0", "floor([HOUR_1_12]/10)").replace("<PartText ", '<PartText angle="-24" ', 1)
        _ad.append(f'<Condition><Expressions><Expression name="aht">[HOUR_1_12] &gt;= 10</Expression></Expressions><Compare expression="aht">{_ht}</Compare></Condition>')
        _ad.append(digit_part(316, 32, 62, 72, 51, "#FFC8EBA8", "[HOUR_1_12]%10").replace("<PartText ", '<PartText angle="-12" ', 1))
        _ad.append(digit_part(356, 84, 62, 72, 51, "#FFA8DCD8", "floor([MINUTE]/10)").replace("<PartText ", '<PartText angle="16" ', 1))
        _ad.append(digit_part(378, 146, 62, 72, 51, "#FF9FD4E8", "[MINUTE]%10").replace("<PartText ", '<PartText angle="36" ', 1))
        amb = (dclock("hh", 225, 20, 180, 190, 168, "#FFCDE8A0") + dclock("mm", 225, 210, 180, 190, 168, "#FF9FD4E8"))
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
    if spec["mode"] in ("analog", "hybrid"):
        scene += analogclock(spec)
    if slug == "rotation":
        scene += rotation_text()
    if slug in ("pilot_bold", "analog_bold", "pilot"):
        scene += datewin_slot(slug)
    if slug == "modular":
        # Stock: weekday plain, day number alone in the pill.
        scene += _parttext(139, 34, 84, 39, 30, "#FFE8EAED", "%s", ["[DAY_OF_WEEK_S]"], align="END")
        scene += _parttext(231, 34, 55, 39, 30, "#FFE8EAED", "%s", ["[DAY_Z]"])
    if slug == "vista":
        # Live sun (stock Artist scene): orbits the lake horizon with
        # the hour instead of sitting static in bg.png.
        scene += ('<Group id="vistaSun" name="vistaSun" x="0" y="0" width="450" height="450" pivotX="0.5" pivotY="0.73">'
                  '<Variant mode="AMBIENT" target="alpha" value="110"/>'
                  '<Transform target="angle" value="[HOUR_0_23] * 15 + [MINUTE] * 0.25 - 180"/>'
                  '<PartDraw x="336" y="104" width="34" height="34"><Ellipse x="0" y="0" width="34" height="34"><Fill color="#FFF6F7CD"/></Ellipse></PartDraw></Group>')
    if slug == "bold_utility":
        scene += datetext(47, 199, 229, 59, "#FF82A0FA")
    if slug == "reveal":
        scene += datetext(176, 145, 101, 22, "#FFE8EAED")
        _pill = lambda x, y, w, h, r: (f'<PartDraw x="{x}" y="{y}" width="{w}" height="{h}"><RoundRectangle x="0" y="0" width="{w}" height="{h}" cornerRadiusX="{r}" cornerRadiusY="{r}"><Fill color="#FF3C3C42"/></RoundRectangle></PartDraw>')
        _linear = (dclock("hh:mm", 25, 172, 400, 95, 75, "#FFFFFFFF") + _pill(191, 271, 64, 34, 17)
                   + _parttext(191, 271, 64, 34, 22, "#FFE8EAED", "%s", ["[SECOND_Z]"], ambient=0))
        _stacked = (dclock("hh", 144, 184, 84, 62, 48, "#FFFFFFFF") + dclock("mm", 144, 240, 84, 62, 48, "#FFFFFFFF")
                    + _pill(240, 189, 64, 105, 32)
                    + _parttext(240, 224, 64, 40, 30, "#FFE8EAED", "%s", ["[SECOND_Z]"], ambient=0))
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
        _circ = ('<PartText x="0" y="0" width="400" height="400"><TextCircular centerX="200" centerY="200" width="380" height="380" '
                 'startAngle="208" endAngle="152" direction="COUNTER_CLOCKWISE" align="CENTER">'
                 '<Font family="facefont" size="32" weight="BOLD" color="[CONFIGURATION.themeColor.0]">'
                 '<Template><![CDATA[%s]]><Parameter expression="[COMPLICATION.TEXT]"/></Template></Font></TextCircular></PartText>')
        _bicon = ('<PartImage x="182" y="322" width="36" height="36"><Variant mode="AMBIENT" target="alpha" value="170"/>'
                  '<Image resource="[COMPLICATION.MONOCHROMATIC_IMAGE]"/></PartImage>')
        scene += (f'<ComplicationSlot slotId="bedtimeArc" x="25" y="25" width="400" height="400" supportedTypes="SHORT_TEXT LONG_TEXT MONOCHROMATIC_IMAGE SMALL_IMAGE">'
                  f'<DefaultProviderPolicy defaultSystemProvider="EMPTY" defaultSystemProviderType="SHORT_TEXT"/>'
                  f'<BoundingArc centerX="200" centerY="200" width="380" height="380" thickness="36" startAngle="152" endAngle="208"/>'
                  f'<Complication type="SHORT_TEXT">{_circ}</Complication><Complication type="LONG_TEXT">{_circ}</Complication>'
                  f'<Complication type="MONOCHROMATIC_IMAGE">{_bicon}</Complication><Complication type="SMALL_IMAGE">{_bicon}</Complication></ComplicationSlot>')
    if slug in ("downtime", "school"):
        # Original linear complication centred at 50%/30% (480 scaler).
        scene += box_slot(slug, 112, 118, 226, 40, "STEP_COUNT", color="[CONFIGURATION.themeColor.0]")
    if slug in ("field",):
        scene += datewin_slot(slug)
    if slug == "adventure":
        scene += _parttext(61, 218, 53, 24, 19, "#FFE8EAED", "%s", ["[DAY_OF_WEEK_S]"])
        scene += _parttext(312, 218, 77, 24, 19, "#FFE8EAED", "%s %s", ["[MONTH_S]", "[DAY_Z]"])
        scene += _parttext(145, 218, 138, 24, 19, "#FFE8EAED", "DIGITAL MODE", [])
    if slug == "expedition":
        # Divider row (Koru y=227/456 -> 224/450): month | weekday | day.
        # The original left pill is "<zone>-AM/PM"; WFF has no zone-name
        # source, so the month takes that pill instead of a fake zone.
        scene += _parttext(288, 160, 39, 30, 22, "#FFC5FE4B", "%s", ["[AMPM_STRING_SHORT]"])
        scene += _parttext(91, 204, 100, 40, 22, "#FFE8EAED", "%s-%s", ["[TIMEZONE_ABB]", "[AMPM_STRING_SHORT]"])
        scene += _parttext(178, 204, 100, 40, 22, "#FFE8EAED", "%s", ["[DAY_OF_WEEK_S]"])
        scene += _parttext(266, 204, 100, 40, 22, "#FFE8EAED", "%s %s", ["[MONTH_S]", "[DAY_Z]"])
        # Sweep second dot (stock SweepSecondHand: fg r5 in bg r10 at r152/456 -> r150/450)
        # Stock analog hour/minute hands (Koru HourHand/
        # SweepMinuteHand) centred on the dial beside the digital
        # clock; drawn as rotating Groups (no hand PNGs in digital mode).
        scene += ('<Group id="expHour" name="expHour" x="0" y="0" width="450" height="450" pivotX="0.5" pivotY="0.5"><Transform target="angle" value="[HOUR_ANGLE]"/>'
                  '<PartDraw x="219" y="140" width="12" height="85"><Rectangle x="0" y="0" width="12" height="85"><Fill color="#FFFFFFFF"/></Rectangle></PartDraw></Group>')
        scene += ('<Group id="expMin" name="expMin" x="0" y="0" width="450" height="450" pivotX="0.5" pivotY="0.5"><Transform target="angle" value="[MINUTE_ANGLE]"/>'
                  '<PartDraw x="220" y="100" width="10" height="125"><Rectangle x="0" y="0" width="10" height="125"><Fill color="#FFC5FE4B"/></Rectangle></PartDraw></Group>')
        scene += ('<Group id="expSec" name="expSec" x="0" y="0" width="450" height="450" pivotX="0.5" pivotY="0.5"><Transform target="angle" value="[SECOND] * 6"/>'
                  '<PartDraw x="215" y="65" width="20" height="20"><Ellipse x="0" y="0" width="20" height="20"><Fill color="#80C5FE4B"/></Ellipse>'
                  '<Ellipse x="5" y="5" width="10" height="10"><Fill color="#FFC5FE4B"/></Ellipse></PartDraw></Group>')
        # Curved bottom arc complication (stock complication-8:
        # 52.4% of 456 -> 236px, TextCircular like the proven bedtime arc)
        _ecirc = ('<PartText x="0" y="0" width="236" height="236"><TextCircular centerX="118" centerY="118" width="190" height="190" '
                  'startAngle="215" endAngle="145" direction="COUNTER_CLOCKWISE" align="CENTER">'
                  '<Font family="facefont" size="22" weight="BOLD" color="#FFE8EAED">'
                  '<Template><![CDATA[%s]]><Parameter expression="[COMPLICATION.TEXT]"/></Template></Font></TextCircular></PartText>')
        scene += (f'<ComplicationSlot slotId="arc8" x="107" y="107" width="236" height="236" supportedTypes="SHORT_TEXT LONG_TEXT">'
                  f'<DefaultProviderPolicy defaultSystemProvider="EMPTY" defaultSystemProviderType="SHORT_TEXT"/>'
                  f'<BoundingArc centerX="118" centerY="118" width="190" height="190" thickness="36" startAngle="145" endAngle="215"/>'
                  f'<Complication type="SHORT_TEXT">{_ecirc}</Complication><Complication type="LONG_TEXT">{_ecirc}</Complication></ComplicationSlot>')
    if slug == "chronograph":
        # Centre stack: date above the hands' centre, digital time just
        # below it, weather complication text under that (Koru centre
        # container at 50%-88 with date -30 / time -14 offsets).
        scene += _parttext(140, 103, 170, 34, 26, "#FF202124", "%s %s", ["[MONTH_S]", "[DAY_Z]"])
        scene += box_slot("wx", 150, 157, 150, 46, "EMPTY", color="#FF202124")
        # Functional subdials (small hours/minutes/seconds in time mode;
        # a stopwatch source does not exist in the v4 source list).
        scene += subdial_hand(124, 225, "[HOUR_0_11] * 30 + [MINUTE] * 0.5")
        scene += subdial_hand(326, 225, "[MINUTE] * 6 + [SECOND] * 0.1")
        scene += subdial_hand(225, 326, "[SECOND] * 6")
        # Central chrono sweep hand (stock #chrono-second-hand: long
        # needle + centre circle, Koru main.css) + timer text at the
        # stock -108 centre offset. WFF has no stopwatch source, so
        # the hand sweeps on wall seconds with millisecond smoothing
        # and the text reads the current minute:second.
        scene += ('<Group id="chronoSweep" name="chronoSweep" x="0" y="0" width="450" height="450" pivotX="0.5" pivotY="0.5">'
                  '<Variant mode="AMBIENT" target="alpha" value="0"/>'
                  '<Transform target="angle" value="[SECOND] * 6 + [MILLISECOND] * 0.006"/>'
                  '<PartDraw x="222" y="35" width="6" height="196"><Rectangle x="0" y="0" width="6" height="196"><Fill color="#FF202124"/></Rectangle></PartDraw>'
                  '<PartDraw x="213" y="213" width="24" height="24"><Ellipse x="0" y="0" width="24" height="24"><Fill color="#FF202124"/></Ellipse></PartDraw></Group>')
        scene += _parttext(155, 100, 140, 38, 30, "#FF202124", "%s:%s", ["[MINUTE]", "[SECOND_Z]"])
    if slug == "arts_culture":
        # Portrait layout (456 -> 450): month/day stacked at left centre,
        # weekday at right centre; artwork and arc time sit in bg/clocks.
        scene += _parttext(39, 176, 52, 28, 24, "#FFBFE8F5", "%s", ["[MONTH_S]"], align="END")
        scene += _parttext(39, 200, 52, 28, 24, "#FFBFE8F5", "%s", ["[DAY_Z]"], align="END")
        scene += _parttext(353, 266, 72, 28, 24, "#FFC8E88A", "%s", ["[DAY_OF_WEEK_S]"], align="START")
    if slug == "corsa":
        # RushHour (480x0.9375): hours-ring current hour @34 color-b in
        # the 155,308,130 ring -> 145,289,122 @32 (main.css:368,339);
        # current-second rect 448,50%,60x44 @28 color-b -> 392,204,56x41
        # @26 (main.css:175,179); date container 228,304,76x98 day @28
        # color-b over date @36 color-d -> 214,285,71x92 (main.css:190-200).
        # Rotating hour disc (stock hours-ring, 130px @480 -> 122px
        # at 145,289): the disc PartImage counter-rotates with the
        # hour angle so the current hour numeral stays at the top
        # marker; the centre text shows the same hour as a value.
        scene += ('<PartImage x="145" y="289" width="122" height="122" pivotX="0.5" pivotY="0.5">'
                  '<Variant mode="AMBIENT" target="alpha" value="150"/><Transform target="angle" value="0 - [HOUR_ANGLE]"/><Image resource="hour_disc"/></PartImage>')
        # Rotating seconds bezel (stock SweepSecondHand digits
        # 00..58 at the rim, max-angle -360): full-face PartImage
        # counter-rotating with the second hand, hidden in ambient.
        scene += ('<PartImage x="0" y="0" width="450" height="450" pivotX="0.5" pivotY="0.5">'
                  '<Variant mode="AMBIENT" target="alpha" value="0"/><Transform target="angle" value="0 - [SECOND] * 6"/><Image resource="sec_bezel"/></PartImage>')
        scene += digit_part(145, 289, 122, 122, 32, "#FFB6D7FC", "[HOUR_1_12]")
        scene += ('<PartDraw x="392" y="204" width="56" height="41"><RoundRectangle x="0" y="0" width="56" height="41" cornerRadiusX="20" cornerRadiusY="20"><Fill color="#FF3A3A42"/></RoundRectangle></PartDraw>'
                  + _parttext(392, 204, 56, 41, 26, "#FFB6D7FC", "%s", ["[SECOND_Z]"], ambient=0))
        scene += _parttext(214, 285, 71, 30, 26, "#FFB6D7FC", "%s", ["[DAY_OF_WEEK_S]"])
        scene += _parttext(214, 321, 71, 56, 34, "#FF6E869C", "%s", ["[DAY_Z]"])
    if slug == "curry":
        # Centre stack (480 -> 450): numeric month-day, then the digital
        # time from SPEC below centre, then weather/complication text.
        scene += _parttext(140, 108, 170, 36, 26, "#FFF0795A", "%s-%s", ["[MONTH_Z]", "[DAY_Z]"])
        scene += box_slot("wx", 170, 161, 111, 26, "EMPTY", color="#FFF0795A", bulb="#FF3A241C")  # scanalog/main.css #complication-0 (w118, y50%+20 @480)
        # Perimeter arc complications (stock rim values), BoundingArc +
        # curved text like Adventure's proven pattern.
        # Quadrant arcs: start15 sweep60, arc container 466 arc-width16 @480 -> 450 (widgets/complication.css; scanalog/main.css ComplicationArc arc-width 16, textArc font24)
        for _aid, (_mid, _prov) in enumerate([(315, "EMPTY"), (45, "EMPTY"), (135, "EMPTY"), (225, "EMPTY")]):
            _a0, _a1 = _mid - 30, _mid + 30
            _circ = (f'<PartText x="0" y="0" width="436" height="436"><TextCircular centerX="218" centerY="218" width="422" height="422" startAngle="{_a0}" endAngle="{_a1}" direction="CLOCKWISE" align="CENTER">'
                     f'<Font family="facefont" size="24" weight="BOLD" color="#FFF0795A"><Template><![CDATA[%s]]><Parameter expression="[COMPLICATION.TEXT]"/></Template></Font></TextCircular></PartText>')
            _track = (f'<PartDraw x="0" y="0" width="436" height="436"><Arc centerX="218" centerY="218" width="407" height="407" startAngle="{_a0}" endAngle="{_a1}"><Stroke color="#FFF0795A" thickness="15" cap="ROUND"/></Arc></PartDraw>')
            scene += (f'<ComplicationSlot slotId="rim{_aid}" x="7" y="7" width="436" height="436" supportedTypes="SHORT_TEXT LONG_TEXT">'
                      f'<DefaultProviderPolicy defaultSystemProvider="{_prov}" defaultSystemProviderType="SHORT_TEXT"/>'
                      f'<BoundingArc centerX="218" centerY="218" width="422" height="422" thickness="15" startAngle="{_a0}" endAngle="{_a1}"/>'
                      f'<Complication type="SHORT_TEXT">{_track}{_circ}</Complication><Complication type="LONG_TEXT">{_track}{_circ}</Complication></ComplicationSlot>')
    if slug == "adventure":
        scene += _parttext(213, 70, 24, 28, 19, "#FFE8EAED", "%s", ["[AMPM_STRING_SHORT]"])
        # Perimeter arc complications from the original (sunset top-left,
        # UV top-right, calories bottom-left, battery bottom-right), as
        # BoundingArc slots with curved TextCircular complication text.
        for aid, mid, provider, ccw in [(0, 315, "EMPTY", False), (1, 45, "EMPTY", False), (2, 225, "EMPTY", True), (3, 135, "EMPTY", True)]:
            a0, a1 = (mid + 28, mid - 28) if ccw else (mid - 28, mid + 28)
            direction = "COUNTER_CLOCKWISE" if ccw else "CLOCKWISE"
            circ = (f'<PartText x="0" y="0" width="400" height="400"><TextCircular centerX="200" centerY="200" width="388" height="388" '
                    f'startAngle="{a0}" endAngle="{a1}" direction="{direction}" align="CENTER">'
                    f'<Font family="facefont" size="17" weight="BOLD" color="[CONFIGURATION.themeColor.0]">'
                    f'<Template><![CDATA[%s]]><Parameter expression="[COMPLICATION.TEXT]"/></Template></Font></TextCircular></PartText>')
            circ_long = circ.replace("[COMPLICATION.TEXT]", "[COMPLICATION.TITLE]")
            _aprog = (f'<PartDraw x="0" y="0" width="400" height="400"><Arc centerX="200" centerY="200" width="380" height="380" startAngle="{mid - 28}" endAngle="{mid + 28}"><Stroke color="#33FFFFFF" thickness="5" cap="ROUND"/></Arc>'
                      f'<Arc centerX="200" centerY="200" width="380" height="380" startAngle="{mid - 28}" endAngle="{mid + 28}"><Transform target="endAngle" value="{mid - 28} + ([COMPLICATION.RANGED_VALUE_VALUE] - [COMPLICATION.RANGED_VALUE_MIN]) * 56 / clamp([COMPLICATION.RANGED_VALUE_MAX] - [COMPLICATION.RANGED_VALUE_MIN], 1, 1000000)"/><Stroke color="[CONFIGURATION.themeColor.0]" thickness="5" cap="ROUND"/></Arc></PartDraw>')
            scene += (f'<ComplicationSlot slotId="arc{aid}" x="25" y="25" width="400" height="400" supportedTypes="SHORT_TEXT LONG_TEXT RANGED_VALUE GOAL_PROGRESS">'
                      f'<DefaultProviderPolicy defaultSystemProvider="{provider}" defaultSystemProviderType="SHORT_TEXT"/>'
                      f'<BoundingArc centerX="200" centerY="200" width="380" height="380" thickness="36" startAngle="{mid - 28}" endAngle="{mid + 28}"/>'
                      f'<Complication type="SHORT_TEXT">{circ}</Complication><Complication type="LONG_TEXT">{circ_long}</Complication><Complication type="RANGED_VALUE">{_aprog}{circ}</Complication><Complication type="GOAL_PROGRESS">{_aprog}{circ}</Complication></ComplicationSlot>')
    if slug == "colorform":
        scene += _parttext(28, 20, 105, 40, 26, "#FFF2994A", "%s", ["[DAY_OF_WEEK_S]"]).replace("<PartText ", '<PartText angle="-20" ', 1)
        scene += _parttext(118, 22, 56, 42, 26, "#FFFFFFFF", "%s", ["[DAY_Z]"])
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
            ("thermal", "Thermal", "#FFFF7572"), ("voltage", "Voltage", "#FF73E1A5"),
            ("ocean", "Ocean Research", "#FFB0F1D9")])
        userconf = (f'\n  <UserConfigurations><ColorConfiguration id="themeColor" displayName="Color" defaultValue="thermal">{opts}'
                    f'</ColorConfiguration></UserConfigurations>')
    if spec.get("layout"):
        lopts = {"create": [("stacked", "Stacked"), ("horizontal", "Horizontal")],
                 "track": [("stacked", "Stacked"), ("linear", "Linear")],
                 "modular": [("default", "Default"), ("linear", "Linear")],
                 "weave": [("digital", "Digital"), ("horizontal", "Horizontal"), ("analog", "Analog")], "colorform": [("stacked", "Stacked"), ("horizontal", "Horizontal")]}[slug]
        opts = "".join(f'<ListOption id="{oid}" displayName="{name}"/>' for oid, name in lopts)
        decl = f'<ListConfiguration id="layout" displayName="Layout" defaultValue="{lopts[0][0]}">{opts}</ListConfiguration>'
        userconf = (f'\n  <UserConfigurations>{decl}</UserConfigurations>' if not userconf
                    else userconf.replace('</UserConfigurations>', decl + '</UserConfigurations>'))
    return (f'<?xml version="1.0"?>\n<!-- Original WFF redraw matching the stock {slug} face layout; own fonts/artwork. -->\n'
            f'<WatchFace width="450" height="450">\n  <Metadata key="CLOCK_TYPE" value="{clock}"/>\n  <Metadata key="PREVIEW_TIME" value="10:09:36"/>{userconf}\n  <Scene backgroundColor="#FF000000">\n{scene}\n  </Scene>\n</WatchFace>\n')
def segment_hand_png(w, h, color, seg):
    # Only the top `seg` fraction of the bitmap is painted; the rest is
    # transparent, so the hand reads as a floating segment (Abstract).
    from PIL import Image, ImageDraw
    s = 3
    img = Image.new("RGBA", (w * s, h * s), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    seg_h = max(6, int(h * seg))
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
def hand_png(w, h, color, outline=False):
    # Rounded bar hand (tip at top), PNG bitmap: the Push validator
    # measures hand assets as bitmaps and does not find vectors.
    from PIL import Image, ImageDraw
    s = 3
    img = Image.new("RGBA", (w * s, h * s), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    col = C(color)
    inset = min(2, max(0, (w - 1) // 2))
    box = [inset * s, 2 * s, (w - inset) * s, (h - 2) * s]
    if outline:
        d.rounded_rectangle(box, radius=max(1, (w // 2)) * s, outline=col, width=max(1, min(3, w // 3)) * s)
    else:
        d.rounded_rectangle(box, radius=max(1, (w // 2)) * s, fill=col)
    return _png_bytes(img.resize((w, h)))
def _png_bytes(img):
    import io
    buf = io.BytesIO(); img.save(buf, format="PNG"); return buf.getvalue()
def _ticks(d, color, r_out=212, major=26, minor=12, wmaj=5, wmin=2, rin_major=None, only_major=False):
    for m in range(60):
        if only_major and m % 5: continue
        is_major = m % 5 == 0
        ln = major if is_major else minor
        a = math.radians(m * 6 - 90)
        d.line([225 + (r_out - ln) * math.cos(a), 225 + (r_out - ln) * math.sin(a),
                225 + r_out * math.cos(a), 225 + r_out * math.sin(a)], fill=color, width=wmaj if is_major else wmin)
def _numerals(d, labels, dist=150, size=44, color=(255,255,255,255), rotate=False):
    for label, hour in labels:
        a = math.radians(hour * 30 - 90)
        x, y = 225 + dist * math.cos(a), 225 + dist * math.sin(a)
        if rotate:
            from PIL import Image, ImageDraw
            tile = Image.new("RGBA", (120, 80), (0, 0, 0, 0))
            td = ImageDraw.Draw(tile)
            _center_text(td, (60, 40), label, _font(size), color)
            _rcw = hour * 30
            if 90 < _rcw < 270: _rcw -= 180
            tile = tile.rotate(-_rcw, resample=Image.BICUBIC, expand=False)
            d._image.paste(tile, (int(x - 60), int(y - 40)), tile)
        else:
            _center_text(d, (x, y), label, _font(size), color)
def _arc_text(d, text, radius, mid_deg, size, color, flip=False, spacing=1.0):
    from PIL import Image, ImageDraw
    total = len(text) * size * 0.74 * spacing
    step = math.degrees(total / radius) / max(len(text), 1)
    for i, ch in enumerate(text):
        ang = mid_deg + (i - (len(text) - 1) / 2) * step * ( -1 if flip else 1)
        a = math.radians(ang - 90)
        x, y = 225 + radius * math.cos(a), 225 + radius * math.sin(a)
        tile = Image.new("RGBA", (90, 90), (0, 0, 0, 0))
        td = ImageDraw.Draw(tile)
        _center_text(td, (45, 45), ch, _font(size), color)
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
        _ticks(d, (120,120,128,255), r_out=132, major=12, minor=7)
    else:
        _ticks(d, (120,120,128,255), r_out=214, major=18, minor=8)
    return _png_bytes(img)
def bg_png(slug):
    from PIL import Image, ImageDraw
    spec = SPEC[slug]; dial = spec.get("dial", "plain")
    img = Image.new("RGBA", (450, 450), (0, 0, 0, 255))
    d = ImageDraw.Draw(img); d._image = img
    W = (255,255,255,255)
    if dial == "analog":
        # Stock AnalogClassic dial (Koru dial_hours 416 + dial_minutes):
        # 60 minute ticks, 12 hour numerals; date/complications are live.
        _ticks(d, (162,194,247,255), major=26, minor=12, wmaj=5, wmin=2)
        _numerals(d, [(str(h), h % 12) for h in range(1,13)], 150, 44, (232,234,237,255))
    elif dial == "pilot":
        _ticks(d, (204,228,223,255), major=10, minor=6, wmaj=3, wmin=2)
        # Stock Pilot numerals are tangential except 6/9, which stay
        # upright (a tangential 6 would read as 9 and vice versa).
        _numerals(d, [(str(h), h % 12) for h in range(1,13) if h % 12 not in (3, 6, 9)], 128, 54, (204,228,223,255), rotate=True)
        _numerals(d, [("6",6),("9",9)], 128, 54, (204,228,223,255))
        for h in (0,3,6,9):
            a = math.radians(h * 30 - 90); x, y = 225 + 202 * math.cos(a), 225 + 202 * math.sin(a)
            d.ellipse([x-9,y-9,x+9,y+9], fill=(204,228,223,255))
        d.rounded_rectangle([360,224,434,270], radius=12, outline=(220,238,232,255), width=4)
    elif dial == "pilotbold":
        # Stock PilotBoldTextElement: numerals 1-12, 3 skipped for date window.
        _ticks(d, (204,228,223,255), major=28, minor=10, wmaj=6, wmin=2); _numerals(d, [(str(h), h % 12) for h in range(1,13) if h % 12 != 3], 122, 84, (204,228,223,255))
        d.rounded_rectangle([350,224,428,270], radius=12, outline=W, width=4)
    elif dial == "analogbold":
        # Stock AnalogBoldTextElement: numerals 1-12, 3 skipped for date window.
        _numerals(d, [(str(h), h % 12) for h in range(1,13) if h % 12 != 3], 128, 150, (162,121,165,255))
        d.rounded_rectangle([352,222,436,272], radius=12, outline=(250,187,255,255), width=4)
    elif dial == "pacific":
        _ticks(d, (140,165,200,255), major=14, minor=7)
        for h in range(12):
            a = math.radians(h * 30 - 90); x, y = 225 + 169 * math.cos(a), 225 + 169 * math.sin(a)
            # Pacific vectors (rwf.apk res/MG.xml,jx.xml,DF.xml,LY.xml,i6.xml,
            # viewport 193, x450/193): large circle r8.2->38px dia, small
            # r7.1->33px, rect_lr 25x12.8->58x30, rect_tb 12.8x18.7->30x44.
            if h in (0,): d.polygon([(x,y+21),(x-24,y-20),(x+24,y-20)], fill=(162,194,247,255))
            elif h in (3,9): d.rounded_rectangle([x-29,y-15,x+29,y+15], radius=13, fill=(162,194,247,255))
            elif h in (6,): d.rounded_rectangle([x-15,y-22,x+15,y+22], radius=13, fill=(162,194,247,255))
            else: d.ellipse([x-16,y-16,x+16,y+16], fill=(48,58,74,255))  # small circle r7.1->33px dia
    elif dial == "field":
        for m in range(12):
            if m in (0, 3, 6, 9): continue
            a = math.radians(m * 30 - 90)
            d.line([225 + 181 * math.cos(a), 225 + 181 * math.sin(a), 225 + 202 * math.cos(a), 225 + 202 * math.sin(a)], fill=(209,171,227,255), width=9)
        _numerals(d, [("3",3),("6",6),("9",9)], 190, 56, (209,171,227,255))
        d.polygon([(212,20),(238,20),(225,40)], fill=(255,121,250,255))
    elif dial == "rotation":
        _ticks(d, (43,54,76,255), r_out=208, major=32, minor=32, wmaj=9, wmin=9, only_major=True)
        # Slot disc lives in the slot layout (bulb=), not bg.png.
    elif dial == "shapes":
        # Exact Lottie res/pt.json (lottiedata_googleshapes, 576x576
        # @60fps, group scale x3, ALL scale .977, x450/576): markers at
        # clock positions 1-12, centre (225,225) r202.5. Sizes = path
        # extent x3 x layer-scale x.977 x450/576; fills from fl/st.
        for (x, y, shp, c, s) in [(225,23,"dia",(196,196,196,255),25),(324,53,"slash",(30,142,62,255),19),(403,122,"dia",(253,215,99,255),19),(428,225,"sq",(197,34,31,255),23),(395,327,"tri",(130,169,232,255),26),(324,401,"pent",(147,66,230,255),23),(126,397,"slash",(129,201,149,255),19),(47,328,"dia",(242,153,0,255),18),(24,225,"sq",(242,139,130,255),23),(50,121,"tri",(26,115,232,255),26),(123,50,"pent",(197,138,249,255),23)]:
            _h = s / 2
            if shp=="dia": d.polygon([(x,y-_h),(x+_h,y),(x,y+_h),(x-_h,y)], fill=c)
            elif shp=="sq": d.rounded_rectangle([x-_h,y-_h,x+_h,y+_h], radius=4, fill=c)
            elif shp=="tri": d.polygon([(x,y-_h),(x+_h,y+_h*0.8),(x-_h,y+_h*0.8)], fill=c)
            elif shp=="slash": d.line([x-_h*0.55,y+_h*0.85,x+_h*0.55,y-_h*0.85], fill=c, width=10)
            else: d.polygon([(x,y-_h),(x+_h,y-_h*0.3),(x+_h*0.65,y+_h),(x-_h*0.65,y+_h),(x-_h,y-_h*0.3)], fill=c)
        # "G" mark (6 G circle+bar): ring d20 at (224,264), bar 21x8.
        d.ellipse([214,254,234,274], outline=(255,255,255,255), width=5)
        d.rectangle([224,260,235,268], fill=(255,255,255,255))
    elif dial == "ink":
        # TidalPool anim_page_0..9 (res/zl1,O21,Ql,yj,-U,8D,3v,VZ,SQ,
        # ht.png) are 512x512 nodpi full-face frames: pool bounds are
        # the full dial, x450/512. Own procedural pool fills it.
        d.ellipse([-40,-40,490,490], fill=(10,10,12,255))
        d.ellipse([0,0,450,450], fill=(16,16,19,255))
        from PIL import Image as _II, ImageFilter as _IF
        import random as _irnd
        _ir = _irnd.Random(23)
        _sheen = _II.new("RGBA", (450,450), (0,0,0,0)); _sd = ImageDraw.Draw(_sheen)
        for _i in range(46):  # smoky wisps swirling in the pool
            _a = _ir.uniform(-0.6, 2.6); _rr = _ir.uniform(30, 145)
            _cx, _cy = 225 + _rr*math.cos(_a)*0.9, 225 + _rr*math.sin(_a)*0.75
            _w, _h = _ir.uniform(28,95), _ir.uniform(10,30)
            _sd.ellipse([_cx-_w,_cy-_h,_cx+_w,_cy+_h], fill=(185,185,200,_ir.randint(14,44)))
        for _i in range(16):  # bright rim curl along the lower edge
            _a = math.radians(_ir.uniform(15,105)); _rr = _ir.uniform(118,134)
            _cx, _cy = 225 + _rr*math.cos(_a), 225 + _rr*math.sin(_a)
            _sd.ellipse([_cx-26,_cy-9,_cx+26,_cy+9], fill=(200,200,212,_ir.randint(28,60)))
        _sheen = _sheen.filter(_IF.GaussianBlur(13))
        img.paste(_sheen, (0,0), _sheen); d = ImageDraw.Draw(img); d._image = img
        _numerals(d, [("12",0),("3",3),("6",6),("9",9)], 196, 31, (215,215,215,255))
    elif dial == "timeintime":
        d.ellipse([12,89,284,361], fill=(38,30,35,255))  # subdial r58 centre (63,96) on 192 grid -> 450 (jsu.java:109-110)
        d.ellipse([16,93,280,357], outline=(200,170,200,255), width=3)
        for _m in range(60):
            _a = math.radians(_m * 6 - 90); _maj = _m % 5 == 0
            _r0, _r1 = (112, 128) if _maj else (120, 128)
            d.line([148 + _r0 * math.cos(_a), 225 + _r0 * math.sin(_a), 148 + _r1 * math.cos(_a), 225 + _r1 * math.sin(_a)], fill=(232,210,230,255), width=4 if _maj else 2)
        _numerals_at = [("12",0),("3",3),("6",6),("9",9)]
        for _lab, _h in _numerals_at:
            _a = math.radians(_h * 30 - 90)
            _center_text(d, (148 + 92 * math.cos(_a), 225 + 92 * math.sin(_a)), _lab, _font(28), (232,210,230,255))
    elif dial == "arcs":
        # Perimeter arc tracks live in arcs_outer_slots() layouts,
        # not bg (slot-owned bulb/arc visuals); dial rings stay.
        d.ellipse([13,13,437,437], outline=(176,228,236,255), width=3)
        d.ellipse([37,37,413,413], outline=(120,180,190,255), width=2)
        d.ellipse([75,75,375,375], outline=(70,100,105,255), width=2)
        _ticks(d, (176,228,236,255), r_out=212, major=16, minor=8)
    elif dial == "chrono":
        d.ellipse([8,8,442,442], fill=(178,188,182,255))
        d.ellipse([55,55,395,395], fill=(242,243,238,255))
        _arc_text(d, "TACHYMETER", 205, 10, 15, (32,33,36,255))
        # Tachymeter scale on the outer bezel (value at clockwise degrees
        # from top, 450-scaled from the 468 bezel): 60 at top, 120 bottom.
        for val, deg in [(60,0),(500,42),(400,55),(300,68),(240,88),(200,108),(180,124),(160,142),(140,158),(120,180),(110,202),(100,218),(90,232),(85,246),(80,258),(75,276),(70,296),(65,316)]:
            a = math.radians(deg - 90); x, y = 225 + 184 * math.cos(a), 225 + 184 * math.sin(a)
            _center_text(d, (x, y), str(val), _font(14), (32,33,36,255))
        _ticks(d, (90,96,92,255), r_out=188, major=19, minor=11)
        _numerals(d, [(str(h), h % 12) for h in range(1,13)], 178, 26, (32,33,36,255))
        # Subdials are 120px at centre +/-108 (Koru) -> centres below.
        for (cx, cy, labs, angs) in [(124,225,["12","3","6","9"],[0,90,180,270]),(326,225,["30","10","20"],[0,90,270]),(225,326,["60","15","30","45"],[0,90,180,270])]:
            d.ellipse([cx-56,cy-56,cx+56,cy+56], fill=(24,24,26,255))
            for lab, ang in zip(labs, angs):
                a = math.radians(ang - 90); _center_text(d, (cx + 38*math.cos(a), cy + 38*math.sin(a)), lab, _font(13), (230,230,225,255))
            # Needles are live PartImages now; bg keeps only the pin.
            d.ellipse([cx-5,cy-5,cx+5,cy+5], fill=(200,230,80,255))
    elif dial == "vista":
        # Stock silhouettes scaled from the 480 original (hill
        # 48,133-398,201; lake 27,210-441,339; fore 87,365-360,449;
        # sun centre 376,129 d37): smooth blobs, palm silhouettes.
        _hill = [(45 + i * 6, 188 - 63 * math.sin((i * 6) / 328 * math.pi) ** 1.2 - i * 0.05) for i in range(55)] + [(373, 200), (45, 206)]
        d.polygon(_hill, fill=(122,165,128,255))
        _lake = [(25, 216)] + [(25 + i * 6, 214 + 14 * math.sin(i / 9)) for i in range(65)] + [(414, 292), (338, 318), (282, 282), (197, 300), (113, 290), (25, 268)]
        d.polygon(_lake, fill=(133,181,238,255))
        _fore = [(82 + i * 6, 368 - 18 * math.sin(i / 11)) for i in range(43)] + [(338, 392), (140, 421), (82, 378)]
        d.polygon(_fore, fill=(196,213,142,255))
        pass  # sun is a live PartDraw (vistaSun) so it tracks the hour
        for (cx, cy, sc) in [(330,278,1.0),(368,258,0.82),(394,274,0.9)]:
            d.polygon([(cx-5*sc,cy+42*sc),(cx+5*sc,cy+42*sc),(cx+3*sc,cy-28*sc),(cx-3*sc,cy-28*sc)], fill=(10,14,12,255))
            for _ang, _ln in [(-155,36),(-110,40),(-65,38),(-25,34),(15,30)]:
                _a = math.radians(_ang); _mx, _my = cx + _ln*0.62*sc*math.cos(_a), cy - 26*sc + _ln*0.62*sc*math.sin(_a)*0.6
                _ex, _ey = cx + _ln*sc*math.cos(_a), _my + 14*sc
                d.line([(cx, cy - 26*sc), (_mx, _my), (_ex, _ey)], fill=(10,14,12,255), width=max(4, int(6*sc)), joint="curve")
    elif dial == "arts":
        # Artwork window exact (artsandculture/main.css:251, 456 grid):
        # #art-container 220x312 at x50% y80 top-middle -> (117,79,
        # 216x308) on 450. Own procedural
        # painting (cypress + swirled sky); no stock artwork ships.
        d.rectangle([117,79,333,387], fill=(110,165,170,255))
        import random as _rnd
        _r = _rnd.Random(11)
        for _i in range(30):  # sky swirls
            _x, _y = _r.randint(126,326), _r.randint(98,200)
            d.arc([_x-26,_y-12,_x+26,_y+12], _r.randint(0,180), _r.randint(200,340), fill=(190,220,215,34), width=2)
        for _i in range(9):  # cream clouds right
            _x, _y = 262+_r.randint(-8,30), 150+_r.randint(0,60)
            d.ellipse([_x-30,_y-12,_x+30,_y+12], fill=(232,226,200,255))
        d.ellipse([286,116,304,134], outline=(240,225,150,255), width=3)  # moon crescent hint
        d.polygon([(117,320),(333,285),(333,387),(117,387)], fill=(122,140,80,255))  # hills/field
        d.polygon([(180,350),(333,320),(333,387),(180,387)], fill=(96,120,70,255))
        import math as _m
        for (cx0, top, base, col) in [(215,95,385,(38,86,44,255)), (185,140,385,(52,110,52,255))]:
            pts = []
            for i in range(15):
                t = i / 14; yv = top + (base-top)*t; wv = 8 + 40*_m.sin(t*_m.pi)**0.7
                pts.append((cx0 - wv + 6*_m.sin(t*9), yv))
            for i in range(14, -1, -1):
                t = i / 14; yv = top + (base-top)*t; wv = 8 + 26*_m.sin(t*_m.pi)**0.7
                pts.append((cx0 + wv + 6*_m.cos(t*7), yv))
            d.polygon(pts, fill=col)
        for (bbox, a0, a1) in [((120,100,300,190),20,300),((150,120,320,210),40,320)]:
            d.arc(bbox, a0, a1, fill=(210,235,225,90), width=3)
        _center_text(d, (225,418), "&", _font(28), (110,122,84,255))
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
            _td.rounded_rectangle([2, 2, _pw + 1, _ph + 1], radius=_ph // 2, fill=(int(_g * 0.55), _g, 36, 255))
            _tile = _tile.rotate(-_rot, resample=__import__("PIL.Image", fromlist=["Image"]).BICUBIC, expand=True)
            img.paste(_tile, (int(_px - _tile.width / 2), int(_py - _tile.height / 2)), _tile)
        d = ImageDraw.Draw(img); d._image = img
    elif dial == "concentric":
        # Minute/second numerals and ticks live in ring_min/ring_sec
        # PNGs (rotated live by Transform); bg only keeps the pill.
        d.rounded_rectangle([268,190,436,262], radius=36, outline=(200,195,185,255), width=5)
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
            _ticks(d, ring, r_out=216, major=16, minor=8)
        d.ellipse([35,35,415,415], outline=(90,96,92,255), width=3)
        if dial == "adventure":
            d.polygon([(225,14),(213,32),(237,32)], fill=(228,228,228,255))
            d.rounded_rectangle([197,80,253,110], radius=9, fill=(58,58,62,255))
            for (dx, dy) in [(55,225),(395,225),(225,398)]:
                d.ellipse([dx-5,dy-5,dx+5,dy+5], fill=(120,120,124,255))
        if dial == "expedition":
            _numerals(d, [(f"{h*5:02d}", h % 12) for h in range(12)], 150, 18, (200,220,190,255))
            # Outer compass/bezel ring (stock: degree numerals and
            # segmented green arcs outside the minute numerals).
            for _deg in range(0, 360, 30):
                _a = math.radians(_deg - 90); _x, _y = 225 + 190 * math.cos(_a), 225 + 190 * math.sin(_a)
                _center_text(d, (_x, _y), str(_deg), _font(13), (170,195,160,255))
            for _s, _e in [(-58, -18), (32, 72), (122, 162), (212, 252)]:
                d.arc([9,9,441,441], _s, _e, fill=(197,254,75,255), width=9)
        _dy = 221 if dial == "adventure" else 205
        if dial == "expedition":
            for (_x0, _x1) in [(91,187),(196,254),(263,359)]:
                d.rounded_rectangle([_x0,204,_x1,242], radius=10, fill=(52,54,58,255))
            d.rounded_rectangle([288,160,327,190], radius=10, fill=(16,20,16,255), outline=(150,170,145,255), width=2)
        else:
            d.rounded_rectangle([53,_dy,129,_dy+33], radius=10, fill=(52,54,58,255))
            d.rounded_rectangle([136,_dy,309,_dy+33], radius=10, fill=(52,54,58,255))
            d.rounded_rectangle([317,_dy,398,_dy+33], radius=10, fill=(52,54,58,255))
    elif dial == "corsa":
        _ticks(d, (105,110,140,255), r_out=214, major=14, minor=7)
        _numerals(d, [(f"{h*5:02d}", h % 12) for h in range(12)], 178, 30, (200,205,228,255))
        # Minor minute numerals (even minutes) on the outer rim.
        for _m in range(0, 60, 2):
            if _m % 5 == 0: continue
            _a = math.radians(_m * 6 - 90); _x, _y = 225 + 200 * math.cos(_a), 225 + 200 * math.sin(_a)
            _center_text(d, (_x, _y), f"{_m:02d}", _font(13), (140,145,168,255))
        # Top bulb with a four-point sparkle, digital pill, hour
        # subdial (dotted rim), heart-rate subdial and date pill.
        d.ellipse([175,55,275,155], fill=(26,24,34,255))
        d.polygon([(225,66),(234,85),(253,94),(234,103),(225,122),(216,103),(197,94),(216,85)], fill=(196,181,235,255))
        d.rounded_rectangle([95,180,225,232], radius=26, fill=(52,52,58,255))
        d.ellipse([145,289,267,411], fill=(24,22,32,255))
        for _m in range(24):
            _a = math.radians(_m * 15 - 90); _x, _y = 206 + 52 * math.cos(_a), 350 + 52 * math.sin(_a)
            d.ellipse([_x-2,_y-2,_x+2,_y+2], fill=(150,150,170,255))
        # HR subdial fill lives in the slot layout (bulb=); bg keeps
        # only the dotted rim below (dial art continuous with the dial).
        pass
        for _m in range(24):
            _a = math.radians(_m * 15 - 90); _x, _y = 330 + 46 * math.cos(_a), 270 + 46 * math.sin(_a)
            d.ellipse([_x-2,_y-2,_x+2,_y+2], fill=(150,150,170,255))
        d.rounded_rectangle([185,300,265,348], radius=24, fill=(74,64,96,255))
        d.rounded_rectangle([392,204,448,245], radius=20, fill=(58,58,66,255))
    elif dial == "curry":
        # Rim segments (PIL angles: 0=east, clockwise); salmon + brown.
        for (start,end,col) in [(195,240,(167,155,147,255)),(-70,-20,(240,121,90,255)),(15,65,(240,121,90,255)),(115,165,(240,121,90,255)),(70,95,(167,155,147,255))]:
            d.arc([7,7,443,443], start, end, fill=col, width=15)
        _ticks(d, (220,220,220,255), r_out=188, major=15, minor=7)
        _numerals(d, [(str(h), h % 12) for h in range(1,13)], 156, 30, (167,155,147,255))
        for _lab, _hh in [(str(h*5 if h else 60), h % 12) for h in range(12)]:
            _a = math.radians(_hh * 30 - 90)
            _center_text(d, (225 + 110 * math.cos(_a), 254 + 110 * math.sin(_a)), _lab, _font(15), (231,224,211,255))
    elif dial == "modular":
        # Stock: only the day number sits in a pill (x200 y36 w140 h42
        # container on the 480 scaler); the weekday is plain text.
        d.rounded_rectangle([231,34,286,73], radius=8, fill=(44,46,52,255))
        d.rounded_rectangle([234,37,283,70], radius=6, fill=(0,0,0,255))
    elif dial in ("active","reveal","boldutility","largescale","track"):
        if dial == "largescale":
            pass  # ring + dot + heart are drawn by the slot layout / preview
        elif dial == "track":
            pass  # perimeter tracker arc lives in track_arc_slot(); bg must not fake progress
        elif dial == "boldutility":
            # Stock outer arcs are arc complications, not decoration.
            _slot(d, 308, 180, 98, ring=None, fillc=(34,44,30,255))
        elif dial == "reveal":
            # simple-rect x132 y139 w216 h202 rx50 on the 480 scaler.
            d.rounded_rectangle([130,135,320,315], radius=47, fill=(38,38,42,255))
        # Bulb discs/rings live in the slot layouts (comp_types bulb=),
        # not bg.png: EMPTY slots show the slot's own empty bulb and
        # populated slots have no double ring/disc. Only the clock
        # pill (dial art, not under a slot) stays in bg.
        if dial == "active": d.rounded_rectangle([35,182,255,272], radius=39, fill=(240,130,180,51), outline=(216,180,216,255), width=3)
    elif dial in ("downtime","bedtime","school"):
        pass  # mode arc text is live PartText letters (flavour-coloured)
    if slug == "abstract":
        # Abstract frame (jsu19: clock-bound r58 + circular frame on
        # 192 grid -> r136/frame on 450): rim + 12 abstract markers.
        d.ellipse([24,24,426,426], outline=(90,90,96,255), width=3)
        d.ellipse([89,89,361,361], outline=(52,52,58,255), width=2)
        for _h in range(12):
            _a = math.radians(_h * 30 - 90); _x, _y = 225 + 186 * math.cos(_a), 225 + 186 * math.sin(_a)
            if _h % 3 == 0: d.ellipse([_x-9,_y-9,_x+9,_y+9], fill=(148,148,148,255))
            else: d.rectangle([_x-7,_y-3,_x+7,_y+3], fill=(110,110,116,255))
    if slug == "create":
        d.polygon([(225,16),(236,37),(256,48),(236,59),(225,80),(214,59),(194,48),(214,37)], fill=(214,232,140,255))
    for _si, (x, y, s, *k) in enumerate(spec.get("slots", [])):
        if spec.get("bulb"): continue  # disc/ring live in the slot layout
        if slug in ("abstract", "ink", "analog", "analog_arcs", "concentric", "pilot", "analog_bold", "pilot_bold", "pacific", "field", "adventure", "expedition", "modular", "bold_utility", "large_scale", "chronograph", "vista", "digital_bold"): continue  # slot layouts own bulb disc/ring; bg must not double-paint
        if k and k[0] == "date":
            d.ellipse([x, y, x + s, y + s], fill=(24,24,28,255)); continue
        if dial == "arcs" and k and k[0] in ("icon_hr", "generic"):
            d.ellipse([x, y, x + s, y + s], fill=(24,24,28,255)); continue
        if dial == "track":
            continue
        if dial in ("analog","timeintime","arcs") or (dial not in ("modular","active","reveal","largescale","rotation","shapes","boldutility","weave","chrono")):
            _ring = None if (dial == "timeintime" and _si == 1) else (C(spec.get("hh", "#FFFFFFFF")) if spec.get("hh") else (255,255,255,255))
            if dial == "arcs":
                _slot(d, x, y, s, ring=None, fillc=(48,50,54,255))
            else:
                _slot(d, x, y, s, ring=_ring, fillc=(24,24,28,255) if (dial == "timeintime" and _si == 1) else (0,0,0,255), width=11 if dial == "analog" else 7)
    # Weave bulbs: no disc in bg; the slot layout paints its own bulb.
    if dial == "colorform":
        d.ellipse([92,20,152,64], fill=(27,27,46,255))
        for (sx, sy, ss) in [(160,100,16),(210,270,14),(400,360,15),(70,330,11)]:
            d.polygon([(sx, sy-ss),(sx+ss//3, sy-ss//3),(sx+ss, sy),(sx+ss//3, sy+ss//3),(sx, sy+ss),(sx-ss//3, sy+ss//3),(sx-ss, sy),(sx-ss//3, sy-ss//3)], fill=(255,255,255,255))
    return _png_bytes(img)
def _heart(d, cx, cy, r, color):
    d.ellipse([cx-r, cy-r, cx, cy], fill=color); d.ellipse([cx, cy-r, cx+r, cy], fill=color)
    d.polygon([(cx-r, cy-r//3), (cx+r, cy-r//3), (cx, cy+r+4)], fill=color)
def _shoe(d, cx, cy, color):
    # Side-profile shoe: flat sole, low sloping upper (no centre peak).
    d.polygon([(cx-13, cy+5),(cx-13, cy-1),(cx-5, cy-4),(cx+3, cy-3),(cx+10, cy+1),(cx+13, cy+5)], fill=color)
    d.rectangle([cx-13, cy+5, cx+13, cy+8], fill=color)
def _font(size, bold=True):
    from PIL import ImageFont
    names = [
        os.path.join(ROOT, "fonts", "facefont.ttf"),
        "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf" if bold
        else "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
        "/usr/share/fonts/google-droid-sans-fonts/DroidSans-Bold.ttf" if bold
        else "/usr/share/fonts/google-droid-sans-fonts/DroidSans.ttf",
    ]
    for n in names:
        if os.path.exists(n):
            return ImageFont.truetype(n, size)
    return ImageFont.load_default()

def _rgba(color):
    return tuple(int(color[i:i + 2], 16) for i in (1, 3, 5, 7))

def _center_text(draw, xy, text, font, fill):
    box = draw.textbbox((0, 0), text, font=font)
    draw.text((xy[0] - (box[2] - box[0]) / 2 - box[0], xy[1] - (box[3] - box[1]) / 2 - box[1]),
              text, font=font, fill=fill)

def _hand(draw, cx, cy, deg, length, width, fill):
    a = math.radians(deg - 90)
    ux, uy = math.cos(a), math.sin(a); px, py = -uy, ux; hw = width / 2
    draw.line([cx - 4*ux, cy - 4*uy, cx + length*ux, cy + length*uy], fill=fill, width=int(width))
    draw.ellipse([cx + length*ux - hw, cy + length*uy - hw, cx + length*ux + hw, cy + length*uy + hw], fill=fill)
    draw.ellipse([cx - 4*ux - hw, cy - 4*uy - hw, cx - 4*ux + hw, cy - 4*uy + hw], fill=fill)

def preview_png(slug, is_digital, accent):
    # Bitmap preview (res/drawable/preview.png): the dial background
    # plus the dynamic elements at PREVIEW_TIME 10:09:36 and sample
    # complication values, mirroring the original faces' previews.
    from PIL import Image, ImageDraw
    img = Image.open(__import__("io").BytesIO(bg_png(slug))).convert("RGBA")
    d = ImageDraw.Draw(img); d._image = img
    spec = SPEC[slug]; W = (255,255,255,255)
    _flav = {o[0]: o[2] for o in spec.get("flavor_opts", [])}
    _defcol = C(_flav[spec.get("flavor_default", spec["flavor_opts"][0][0])].split()[0]) if _flav else W
    if slug == "concentric":
        from PIL import Image as _Img
        _sec = _Img.open(__import__("io").BytesIO(ring_png("ring_sec"))).rotate(-210, resample=_Img.BICUBIC, center=(225,225))
        _min = _Img.open(__import__("io").BytesIO(ring_png("ring_min"))).rotate(-57, resample=_Img.BICUBIC, center=(225,225))
        img.paste(_sec, (0,0), _sec); img.paste(_min, (0,0), _min)
        # Numerals stay upright (stock counter-rotates): draw them at
        # their rotated ring positions without rotating the glyphs.
        for _rot, _r, _col, _fs in [(210, 205, (220,200,175,255), 20), (57, 117, (200,200,200,255), 20)]:
            for _h in range(12):
                _a = math.radians(_h * 30 + _rot - 90)
                _center_text(d, (225 + _r * math.cos(_a), 225 + _r * math.sin(_a)), f"{_h*5:02d}", _font(_fs), _col)
        d.rounded_rectangle([268,190,436,262], radius=36, fill=(0,0,0,255), outline=(200,195,185,255), width=5)
    if slug in ("bedtime", "downtime", "school"):
        _mt = {"bedtime": ("BEDTIME",148,30), "downtime": ("DOWNTIME MODE",131,26), "school": ("SCHOOL MODE",131,26)}[slug]
        _arc_text(d, _mt[0], _mt[1], 0, _mt[2], _defcol, spacing=1.19)
    if slug == "vista":
        d.ellipse([336,104,370,138], fill=(246,247,205,255))  # live sun, sample position
    kind_sample = {"hr": "68", "steps": "5,275", "weather": "28°", "sec": "36", "generic": "68", "comp_hr": "68", "comp_steps": "5,275", "ring_hr": "68"}
    arc_sample = {"modular": ["78", "52-137", "5,275", "70"], "bold_utility": ["100", "5,275", "68", "28°"], "concentric": ["28°", "68", "5,275", "70"]}
    if slug in ("modular", "active", "bold_utility", "concentric", "corsa"):
        _size, _thick, _col = {"modular": (420, 11, [(102,229,138,255),(255,110,110,255),(102,229,138,255),(255,196,107,255)]), "active": (416, 13, (240,130,180,255)), "bold_utility": (414, 18, (138,154,255,255)), "concentric": (355, 4, (157,168,178,255)), "corsa": (434, 11, (182,215,252,255))}[slug]
        _cols = _col if isinstance(_col, list) else [_col] * 4
        _x0 = 225 - _size // 2; _r = _size / 2 - _thick / 2
        for _q in range(4):
            if slug == "active" and _q == 1: continue
            _sw = {"concentric": [55, 55, 63, 63]}.get(slug, [60, 60, 60, 60])[_q]
            _s = _q * 90 + (23 if (slug == "concentric" and _q == 1) else 15); _m = _s + _sw // 2
            d.arc([225-_r, 225-_r, 225+_r, 225+_r], _s - 90, _s + _sw - 90, fill=(80,80,80,255), width=_thick)
            d.arc([225-_r, 225-_r, 225+_r, 225+_r], _s - 90, _s + 36 - 90, fill=_cols[_q], width=_thick)
            _a = math.radians(_m); _rt = _r
            _alab = ({"active": ["500", "2K", "8", "7mi"], "corsa": ["68", "5,275", "28°", "70"]} | arc_sample).get(slug, ["68"]*4)[_q]
            _lr = (_rt + 16) if slug == "active" else (_rt - 2) if slug == "concentric" else (_rt - 18)
            _center_text(d, (225 + _lr * math.sin(_a), 225 - _lr * math.cos(_a)), _alab, _font(18 if slug == "active" else 20), (232,195,160,255) if slug == "concentric" else W)
    if slug == "reveal":
        # Stock preview samples (varied providers, not uniform 68):
        # magenta 500, 6:32 PM, green steps, red heart rate,
        # teal weather, blue activity icon.
        _rs = [("500", (255,64,180,255), None), ("6:32", (200,200,210,255), None),
               ("5,275", (110,230,130,255), "shoe"), ("68", (255,90,90,255), "heart"),
               ("28°", (110,200,190,255), None), ("", (120,170,255,255), "shoe")]
        for _i, (x, y, s, *k) in enumerate(spec.get("slots", [])):
            _txt, _col, _icon = _rs[_i % len(_rs)]
            d.arc([x+3, y+3, x+s-3, y+s-3], -90, [-90+210, -90+150, -90+230, -90+200, -90+170, -90+130][_i % 6], fill=_col, width=7)
            if _txt: _center_text(d, (x+s/2, y+s/2 - (6 if _icon else 0)), _txt, _font(24 if len(_txt) > 3 else 28), W)
            if _i == 1: _center_text(d, (x+s/2, y+s/2 + 22), "PM", _font(16), W)
            if _i == 4:
                _center_text(d, (x+s/2 - 18, y+s - 20), "16", _font(13), W); _center_text(d, (x+s/2 + 18, y+s - 20), "34", _font(13), W)
            if _icon == "heart": _heart(d, x+s/2, y+s-28, 10, (255,90,90,255))
            elif _icon == "shoe": _shoe(d, x+s/2, y+s-26, _col)
    if slug == "active":
        # Live-stock layout: TL runner (no ring), TC steps ~270deg ring,
        # R larger HR bulb (arc+dot), BL broken heart, BC weather seg-arc.
        _pink = (240,130,180,255); _lav = (216,180,216,255)
        for _i, (x, y, s, *k) in enumerate(spec.get("slots", [])[:5]):
            _cx, _cy = x+s/2, y+s/2
            # erase the bg full ring, redraw as partial arc (R bulb thicker)
            d.ellipse([x-2, y-2, x+s+2, y+s+2], fill=(34,26,38,255))
            if _i == 0:
                d.ellipse([_cx+7,_cy-24,_cx+19,_cy-12], fill=_lav)
                d.line([_cx+5,_cy-6,_cx-5,_cy+6], fill=_lav, width=7); d.line([_cx-5,_cy+6,_cx-18,_cy+1], fill=_lav, width=7)
                d.line([_cx-5,_cy+6,_cx+1,_cy+20], fill=_lav, width=7); d.line([_cx+5,_cy-6,_cx+19,_cy+1], fill=_lav, width=7)
            elif _i == 1:
                d.arc([x+3,y+3,x+s-3,y+s-3], -90, 180, fill=_pink, width=10)
                _center_text(d, (_cx,_cy-8), "5,275", _font(26), W); _shoe(d, _cx, y+s-26, _pink)
            elif _i == 2:
                d.arc([x+3,y+3,x+s-3,y+s-3], -90, 190, fill=_pink, width=13)
                d.ellipse([_cx-5,y+2,_cx+5,y+12], fill=(235,235,240,255))
                _center_text(d, (_cx,_cy-6), "68", _font(30), W); _heart(d, _cx, _cy+22, 12, _pink)
            elif _i == 3:
                _heart(d, _cx, _cy-4, 20, _lav)
                d.line([_cx-2,_cy-16,_cx+3,_cy-2,_cx-3,_cy+8], fill=(34,26,38,255), width=4)
            elif _i == 4:
                d.arc([x+3,y+3,x+s-3,y+s-3], -90, 60, fill=_pink, width=10); d.arc([x+3,y+3,x+s-3,y+s-3], 70, 150, fill=(200,190,195,255), width=10); d.arc([x+3,y+3,x+s-3,y+s-3], 160, 180, fill=W, width=10)
                _center_text(d, (_cx,_cy-8), "28°", _font(26), W)
                _center_text(d, (x+8, y+s-6), "16", _font(13), W); _center_text(d, (x+s-8, y+s-6), "34", _font(13), W)
    if slug in ("analog", "analog_arcs"):
        # Preview mirrors the slot-owned bulbs: disc under every bulb,
        # sample progress ring on the ranged bulbs (analog hr,
        # analog_arcs hr/steps), perimeter tracks on the arc slots.
        for (x, y, s, *k) in spec.get("slots", []):
            d.ellipse([x, y, x + s, y + s], fill=(36,36,40,255))
            if (k and k[0] in ("hr", "steps")) or slug == "analog":
                d.arc([x+3, y+3, x+s-3, y+s-3], -60, 200, fill=C(spec.get("hh", "#FFFFFFFF")), width=6)
        if slug == "analog_arcs":
            for _mid in (315, 45, 225, 135):
                d.arc([18,18,432,432], _mid - 28 - 90, _mid + 28 - 90, fill=(56,102,114,255), width=5)
    for i, (x, y, s, *k) in enumerate(spec.get("slots", [])):
        if slug in ("shapes", "rotation", "reveal", "active", "chronograph", "analog_arcs", "abstract", "ink"): continue
        if spec.get("bulb"): d.ellipse([x, y, x + s, y + s], fill=C(spec["bulb"][0] if isinstance(spec["bulb"], tuple) else spec["bulb"]))  # preview of the slot-owned bulb disc
        if slug == "modular":
            d.ellipse([x, y, x + s, y + s], fill=(51,51,51,255))
            _cx, _cy = x + s/2, y + s/2
            if i == 0: _heart(d, _cx, _cy, 16, (255,90,110,255))
            elif i == 2: _shoe(d, _cx, _cy, (90,180,255,255))
            else:
                d.polygon([(_cx,_cy-18),(_cx+5,_cy-5),(_cx+18,_cy-4),(_cx+7,_cy+4),(_cx+10,_cy+17),(_cx,_cy+9),(_cx-10,_cy+17),(_cx-7,_cy+4),(_cx-18,_cy-4),(_cx-5,_cy-5)], fill=(255,200,80,255))
            continue
        if slug == "weave":
            _icx, _icy = x + s/2, y + s/2
            if i == 0:  # sparkle
                d.polygon([(_icx,_icy-22),(_icx+6,_icy-6),(_icx+22,_icy),(_icx+6,_icy+6),(_icx,_icy+22),(_icx-6,_icy+6),(_icx-22,_icy),(_icx-6,_icy-6)], fill=W)
            else:  # runner glyph (head + stride lines)
                d.ellipse([_icx+8,_icy-20,_icx+20,_icy-8], fill=W)
                d.line([_icx+6,_icy-4,_icx-4,_icy+6], fill=W, width=6)
                d.line([_icx-4,_icy+6,_icx-16,_icy+2], fill=W, width=6)
                d.line([_icx-4,_icy+6,_icx+2,_icy+18], fill=W, width=6)
                d.line([_icx+6,_icy-4,_icx+18,_icy+2], fill=W, width=6)
            continue
        kind = k[0] if k else "generic"
        if kind in ("date", "date_slot"): continue
        if slug in ("adventure", "expedition", "bold_utility"):
            d.ellipse([x, y, x + s, y + s], fill=(51,51,51,255))
        if slug == "large_scale":
            d.arc([x, y, x + s, y + s], -90, 230, fill=(128,253,213,255), width=14)
            d.ellipse([173,246,189,262], fill=(255,255,255,255))
            _heart(d, 225, 361, 18, (128,253,213,255))
        _txt = "36" if (slug == "bold_utility" and kind == "sec") else "10" if (slug == "expedition" and i == 0) else kind_sample.get(kind, "68")
        _center_text(d, (x + s/2, y + s/2 + (-14 if slug == "adventure" else 16 if slug == "track" else -(8 if kind in ("hr", "comp_hr") else 0))), _txt, _font(44 if (slug == "bold_utility" and kind == "sec") else 28 if s < 120 else 40), (255,117,114,255) if slug == "adventure" else (217,249,157,255) if (slug == "bold_utility" and kind == "sec") else W)
        if slug == "adventure" and kind == "comp_hr": _heart(d, x + s/2, y + s - 34, 11, (255,117,114,255))
        elif slug == "adventure" and kind == "comp_steps": _shoe(d, x + s/2, y + s - 30, (255,117,114,255))
        elif slug == "track" and kind == "comp_steps":
            _cx, _cy = x + s/2, y + 26
            _pts = [(-17,6),(-15,-2),(-8,-7),(-2,-13),(4,-7),(10,-3),(17,2),(17,7)]
            _ca, _sa = math.cos(math.radians(-28)), math.sin(math.radians(-28))
            d.polygon([(_cx+px*_ca-py*_sa, _cy+px*_sa+py*_ca) for px, py in _pts], fill=W)
        elif kind in ("hr", "comp_hr"):
            hx, hy = x + s/2, y + s/2 + 24
            d.ellipse([hx-11, hy-6, hx, hy+5], fill=C(spec.get("hh", "#FFFFFFFF"))); d.ellipse([hx, hy-6, hx+11, hy+5], fill=C(spec.get("hh", "#FFFFFFFF")))
            d.polygon([(hx-11, hy), (hx+11, hy), (hx, hy+13)], fill=C(spec.get("hh", "#FFFFFFFF")))
    if slug == "shapes":
        d.ellipse([173,281,274,382], fill=C(spec["bulb"]))
        for _r in range(3):
            for _cc in range(4): d.ellipse([203+_cc*15,315+_r*15,211+_cc*15,323+_r*15], fill=(255,110,70,255))
    if slug == "colorform":
        from PIL import Image as _CF
        for (_px,_py,_dv) in [(76,38,1),(225,38,0),(76,225,0),(225,225,9)]:
            _dt = _CF.open(__import__("io").BytesIO(digit_bitmap(_dv)))
            img.paste(_dt, (_px,_py), _dt); d = ImageDraw.Draw(img); d._image = img
    for el in spec.get("digital", []):
        if slug == "colorform": continue
        if el[0] == "quad" and slug == "create":
            # Stock centre style: big fuzzy digits 0/4 over 2/8 with
            # sparkles. Seeded PIL fuzz (own art) approximates the fur.
            import random as _cr
            _rng = _cr.Random(42)
            for (cx, cy, txt, col) in [(192, 159, "0", (168,224,99,255)), (314, 164, "4", (246,193,151,255)), (192, 309, "2", (242,153,74,255)), (314, 314, "8", (217,107,217,255))]:
                for _ in range(140):
                    _ox, _oy = _rng.randint(-52,52), _rng.randint(-62,62)
                    if (_ox/52)**2 + (_oy/62)**2 > 1: continue
                    d.ellipse([cx+_ox-3, cy+_oy-3, cx+_ox+3, cy+_oy+3], fill=col[:3]+(70,))
                _center_text(d, (cx, cy), txt, _font(160), col)
                for _ in range(7):
                    _sx, _sy = cx+_rng.randint(-38,38), cy+_rng.randint(-48,48)
                    d.polygon([(_sx,_sy-7),(_sx+2,_sy-2),(_sx+7,_sy),(_sx+2,_sy+2),(_sx,_sy+7),(_sx-2,_sy+2),(_sx-7,_sy),(_sx-2,_sy-2)], fill=(255,255,255,220))
        elif el[0] == "quad":
            _, x, y, w, h, size, colors = el
            _last9 = "9" if slug == "digital_bold" else "8"
            _defquad = ["#FFFFCBC9", "#FFF99586", "#FFFDB78F", "#FFFFCAED"]
            for _qi, (dx, dy, txt, col) in enumerate([(x, y, "1", colors[0]), (x + w/2, y, "0", colors[1]), (x, y + h/2, "0", colors[2]), (x + w/2, y + h/2, _last9, colors[3])]):
                _center_text(d, (dx + w/4, dy + h/4), txt, _font(size), C(col) if col.startswith("#") else C(_defquad[_qi]))
        else:
            fmt, x, y, w, h, size, color = el[:7]
            text = {"hh": "10", "mm": "09", "hh:mm": "10:09", "hh:mm:ss": "10:09:36 AM" if slug == "curry" else "10:09:36"}[fmt]
            if slug == "weave":
                from PIL import Image as _WV
                _tile = _WV.new("RGBA", (220, h), (0,0,0,0)); _wd = ImageDraw.Draw(_tile)
                _center_text(_wd, (110, h/2), text, _font(size), C(color))
                _tile = _tile.resize((w, h))
                img.paste(_tile, (x, y), _tile); d = ImageDraw.Draw(img); d._image = img
            else:
                _center_text(d, (x + w/2, y + h/2), text, _font(size), C(color) if color.startswith("#") else _defcol if _flav else (255,117,114,255))
    if slug == "track":
        # Preview sample of track_arc_slot(): track sweep plus a
        # 62% progress sweep and its end indicator (PIL angles are
        # WFF angles - 90).
        d.arc([11,11,439,439], -76.7, 256.7, fill=(132,132,138,255), width=22)
        d.arc([11,11,439,439], -76.7, 130.0, fill=(189,189,197,255), width=22)
        _ta = math.radians(13.263 + 0.62 * 333.474)
        _tx, _ty = 225 + 214 * math.sin(_ta), 225 - 214 * math.cos(_ta)
        d.ellipse([_tx-8,_ty-8,_tx+8,_ty+8], fill=(0,0,0,255))
        d.ellipse([_tx-4,_ty-4,_tx+4,_ty+4], fill=W)
        _center_text(d, (225, 112), "5,275", _font(28), W)
    if spec.get("prime"):
        d.text((42, 116), "Ten", font=_font(75), fill=C("#FFF8908B"))
        d.text((42, 201), "Oh", font=_font(75), fill=W)
        _center_text(d, (330, 315), "Nine", _font(75), W)
    if slug == "adventure":
        _center_text(d, (225, 95), "AM", _font(15), W)
        for txt, mid, flip in [("6:32PM", 315, False), ("UV 3", 45, False), ("1,500", 225, True), ("FULL", 135, True)]:
            _arc_text(d, txt, 190, mid, 17, (255,117,114,255), flip=flip)
    if slug == "colorform":
        from PIL import Image as _Im
        _tile = _Im.new("RGBA", (120, 44), (0, 0, 0, 0)); _td = ImageDraw.Draw(_tile)
        _center_text(_td, (60, 22), "THU", _font(26), C("#FFF2994A"))
        _tile = _tile.rotate(20, resample=_Im.BICUBIC, expand=True)
        d._image.paste(_tile, (52 - _tile.width // 2, 74 - _tile.height // 2), _tile)
        _center_text(d, (122, 42), "24", _font(26), W)
        # Gloss highlights (preview only; live Font text is single-colour).
        _gl = Image.new("RGBA", (450,450), (0,0,0,0)); _gd = ImageDraw.Draw(_gl)
        for _cx, _cy in [(120,120),(330,120),(120,330),(330,330)]:
            _gd.ellipse([_cx-26,_cy-52,_cx+2,_cy+6], fill=(255,255,255,48))
            _gd.ellipse([_cx+8,_cy+18,_cx+22,_cy+36], fill=(255,255,255,38))
        img.paste(_gl, (0,0), _gl); d = ImageDraw.Draw(img); d._image = img
    if spec["mode"] in ("analog", "hybrid"):
        rx, ry, rw, rh = spec.get("analog_rect", (0, 0, 450, 450))
        pcx, pcy = rx + rw // 2, ry + rh // 2
        def _draw_hand(deg, length, width, fill, outline=False):
            if outline:
                a = __import__("math").radians(deg - 90)
                ux, uy = __import__("math").cos(a), __import__("math").sin(a); px, py = -uy, ux; hw2 = width / 2
                pts = [(pcx - 12*ux + hw2*px, pcy - 12*uy + hw2*py), (pcx + length*ux + hw2*px, pcy + length*uy + hw2*py),
                       (pcx + length*ux - hw2*px, pcy + length*uy - hw2*py), (pcx - 12*ux - hw2*px, pcy - 12*uy - hw2*py)]
                d.line(pts + [pts[0]], fill=fill, width=3, joint="curve")
            else:
                _hand(d, pcx, pcy, deg, length, width, fill)
        if slug == "abstract":
            for deg, length, gap, width, col in [(305, spec["hour_len"], spec["hour_gap"], spec["hw"], spec["hh"]), (54, spec["min_len"], spec["min_gap"], spec["mw"], spec["mh"])]:
                a = __import__("math").radians(deg - 90)
                ux, uy = __import__("math").cos(a), __import__("math").sin(a)
                sx, sy = pcx + gap * ux, pcy + gap * uy
                ex, ey = pcx + length * ux, pcy + length * uy
                d.line([sx, sy, ex, ey], fill=C(col), width=width)
                d.ellipse([ex-width/2, ey-width/2, ex+width/2, ey+width/2], fill=C(col))
                d.ellipse([sx-width/2, sy-width/2, sx+width/2, sy+width/2], fill=C(col))
        else:
            if not spec.get("hide_hour"):
                _draw_hand(304, spec.get("hour_len", 165), spec.get("hw", 22), C(spec["hh"]), spec.get("outline_h", False))
            _draw_hand(60, spec.get("min_len", 195), spec.get("mw", 12), C(spec["mh"]), spec.get("outline_m", False))
        if spec.get("sec_style") == "dot":
            a = __import__("math").radians(216 - 90)
            dx, dy = pcx + spec.get("sec_len", 205) * __import__("math").cos(a), pcy + spec.get("sec_len", 205) * __import__("math").sin(a)
            r = spec.get("sw", 26) // 2
            d.ellipse([dx - r, dy - r, dx + r, dy + r], fill=C(spec["sh"]))
        elif not spec.get("no_second"):
            _draw_hand(228 if slug == "rotation" else 192, spec.get("sec_len", 205), spec.get("sw", 5), C(spec["sh"]))
        if slug == "rotation":
            from PIL import Image as _Im, ImageDraw as _ID
            for txt, deg, length, col in [("MAY 24", 304, spec.get("hour_len", 136), (20,20,30,255)), ("THURSDAY", 51, spec.get("min_len", 190), (255,255,255,255))]:
                tile = _Im.new("RGBA", (150, 30), (0,0,0,0)); td = _ID.Draw(tile)
                _center_text(td, (75, 15), txt, _font(38), col)
                tile = tile.rotate(deg - 90 if deg < 180 else -(deg - 270), resample=_Im.BICUBIC, expand=True)
                a = __import__("math").radians(deg - 90)
                tx, ty = pcx + length*0.60*__import__("math").cos(a), pcy + length*0.60*__import__("math").sin(a)
                d._image.paste(tile, (int(tx - tile.width/2), int(ty - tile.height/2)), tile)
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
    if slug in ("pilot_bold", "analog_bold", "pilot"):
        _dc = {"pilot": (397, 247), "pilot_bold": (389, 247), "analog_bold": (394, 247)}[slug]
        _center_text(d, _dc, "24", _font(32), (250,187,255,255) if slug == "analog_bold" else W)
    if slug == "rotation":
        _center_text(d, (225, 314), "7", _font(48), (0,0,0,255))
    if slug == "time_in_time":
        _center_text(d, (361, 214), "MAY", _font(25), W)
        _center_text(d, (361, 240), "24", _font(22), W)
        d.rounded_rectangle([352,182,370,198], radius=3, outline=W, width=2)
        d.line([352,187,370,187], fill=W, width=2)
        # Stock bulb glyphs: cloud under the weather value, heart under
        # the heart-rate value, and a white dot at each ring's end.
        for _bx, _by, _clk in [(308,97,35),(308,353,305)]:
            _a = math.radians(_clk - 90); _dx, _dy = _bx + 50*math.cos(_a), _by + 50*math.sin(_a)
            d.ellipse([_dx-6,_dy-6,_dx+6,_dy+6], fill=W)
        d.ellipse([295,115,311,126], fill=(244,143,177,255)); d.ellipse([305,112,323,124], fill=(244,143,177,255))
        d.rectangle([295,120,323,127], fill=(244,143,177,255))
        _heart(d, 308, 383, 10, (244,143,177,255))
    if slug == "analog_arcs":
        _heart(d, 225, 158, 18, (175,180,185,255))
        _center_text(d, (118, 246), "68", _font(34), W); _heart(d, 118, 278, 12, (176,228,236,255))
        _center_text(d, (335, 246), "THU", _font(20), W); _center_text(d, (335, 272), "MAY 24", _font(16), W)
        _center_text(d, (225, 342), "5,275", _font(28), W); _shoe(d, 225, 374, (176,228,236,255))
        for txt, mid in [("6:32PM", 315), ("UV 3", 45), ("500", 225), ("28°", 135)]:
            _arc_text(d, txt, 228, mid, 19, (200,235,240,255), flip=mid in (135, 225))
    if slug == "analog":
        _sx, _sy, _ss = spec["slots"][0][:3]
        _a = math.radians(320 - 90)
        d.ellipse([_sx + _ss/2 + _ss//2*math.cos(_a) - 7, _sy + _ss/2 + _ss//2*math.sin(_a) - 7, _sx + _ss/2 + _ss//2*math.cos(_a) + 7, _sy + _ss/2 + _ss//2*math.sin(_a) + 7], fill=W)
    if slug == "field":
        _center_text(d, (225, 280), "THU 24", _font(22), (238,205,248,255))
    if slug == "adventure":
        _center_text(d, (101, 211), "THU", _font(22), W)
        _center_text(d, (368, 211), "MAY 24", _font(20), W)
        _center_text(d, (237, 211), "DIGITAL MODE", _font(19), W)
    if slug == "expedition":
        _center_text(d, (287, 161), "AM", _font(16), (197,254,75,255))
        _center_text(d, (139, 224), "PDT-AM", _font(18), W)
        _center_text(d, (225, 224), "THU", _font(21), W)
        _center_text(d, (311, 224), "MAY 24", _font(20), W)
    if slug == "expedition":
        _ha = math.radians(305 - 90); d.line([225,225,225+78*math.cos(_ha),225+78*math.sin(_ha)], fill=(255,255,255,255), width=11)
        _ma = math.radians(54 - 90); d.line([225,225,225+118*math.cos(_ma),225+118*math.sin(_ma)], fill=(197,254,75,255), width=9)
        _sa = math.radians(216 - 90); _sx2, _sy2 = 225 + 150 * math.cos(_sa), 225 + 150 * math.sin(_sa)
        d.ellipse([_sx2-10,_sy2-10,_sx2+10,_sy2+10], fill=(197,254,75,128)); d.ellipse([_sx2-5,_sy2-5,_sx2+5,_sy2+5], fill=(197,254,75,255))
    if slug == "chronograph":
        _a = math.radians(36 - 90); d.line([225, 225, 225 + 185*math.cos(_a), 225 + 185*math.sin(_a)], fill=(32,33,36,255), width=5)
        _center_text(d, (225, 120), "MAY 24", _font(24), (32,33,36,255))
        _center_text(d, (225, 180), "28°", _font(20), (32,33,36,255))
        for (cx, cy, deg) in [(124, 225, 304), (326, 225, 54), (225, 326, 192)]:
            a = math.radians(deg - 90)
            d.line([cx, cy, cx + 52 * math.cos(a), cy + 52 * math.sin(a)], fill=(200, 230, 80, 255), width=4)
    if slug == "arts_culture":
        _center_text(d, (67, 189), "MAY", _font(24), (191,232,245,255))
        _center_text(d, (67, 213), "24", _font(24), (191,232,245,255))
        _center_text(d, (373, 278), "THU", _font(24), (200,232,138,255))
        from PIL import Image as _AI
        for _txt, _cx, _cy, _ang, _col in [("1",293,50,-24,(205,232,160,255)),("0",347,68,-12,(200,235,168,255)),("0",387,120,16,(168,220,216,255)),("9",409,182,36,(159,212,232,255))]:
            _t = _AI.new("RGBA", (70,80), (0,0,0,0)); _td = ImageDraw.Draw(_t)
            _center_text(_td, (35,40), _txt, _font(51), _col)
            _t = _t.rotate(-_ang, resample=_AI.BICUBIC, expand=True)
            d._image.paste(_t, (int(_cx-_t.width/2), int(_cy-_t.height/2)), _t)
    if slug == "create":
        pass  # stock centre style shows only the four big digits + diamond
    if slug == "corsa":
        _center_text(d, (206, 350), "10", _font(32), W)
        _center_text(d, (420, 224), "36", _font(26), W)
        _center_text(d, (249, 300), "THU", _font(26), W)
        _center_text(d, (249, 349), "24", _font(34), W)
    if slug == "curry":
        _center_text(d, (225, 126), "05-24", _font(26), (240,121,90,255))
        _center_text(d, (225, 171), "28°", _font(20), (240,121,90,255))
        for _txt, _cdeg in [("500",262),("65",35),("5,275",128),("68",178)]:
            _arc_text(d, _txt, 205, _cdeg, 20, (240,121,90,255), flip=_cdeg > 90)
    if slug == "modular":
        _center_text(d, (195, 71), "THU", _font(28), W); _center_text(d, (255, 71), "24", _font(28), W)
    if slug in ("bedtime",):
        _arc_text(d, "7:30AM", 142, 180, 26, _defcol, flip=True)
        d.ellipse([168,342,192,366], outline=_defcol, width=3)
        d.line([180,354,180,346], fill=_defcol, width=3); d.line([180,354,187,358], fill=_defcol, width=3)
    if slug in ("downtime", "school"):
        _shoe(d, 186, 140, _defcol)
        _center_text(d, (232, 137), "5,275", _font(24), _defcol)
        _arc_text(d, "MAGGIE", 131, 180, 26, _defcol, flip=True)
    if slug == "bold_utility":
        _center_text(d, (170, 224), "THU 24", _font(44), (130,160,250,255))
    if slug == "reveal":
        d.rounded_rectangle([191,271,255,305], radius=17, fill=(60,60,66,255))
        _center_text(d, (227, 160), "THU 24", _font(22), W)
        _center_text(d, (223, 288), "36", _font(22), W)
    return _png_bytes(img)

def write(path, content):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    if isinstance(content, bytes):
        open(path, "wb").write(content)
    else:
        open(path, "w").write(content)
def main():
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
        _editable = "true" if (_spec0.get("slots") or slug in ARC_SLOTS or _spec0.get("arc_slot") or _spec0.get("flavor_opts") or _spec0.get("flavor") or _spec0.get("layout") or slug in ("reveal", "bedtime", "downtime", "school", "pilot_bold", "analog_bold", "pilot", "field", "curry", "chronograph", "arts_culture", "colorform")) else "false"
        write(os.path.join(mod, "src/main/res/xml/watch_face_info.xml"),
              f'<?xml version="1.0" encoding="utf-8"?>\n<WatchFaceInfo>\n    <Preview value="@drawable/preview" />\n    <Category value="CATEGORY_EMPTY" />\n    <Editable value="{_editable}" />\n</WatchFaceInfo>\n')
        write(os.path.join(mod, "src/main/res/raw/watchface.xml"), watchface(slug, is_digital, accent))
        write(os.path.join(mod, "src/main/res/drawable/bg.png"), bg_png(slug))
        if slug == "concentric":
            write(os.path.join(mod, "src/main/res/drawable/ring_min.png"), ring_png("ring_min"))
            write(os.path.join(mod, "src/main/res/drawable/ring_sec.png"), ring_png("ring_sec"))
        if SPEC[slug].get("flavor_opts") and SPEC[slug].get("dial_accent"):
            _base, _dial = dial_layers(slug)
            write(os.path.join(mod, "src/main/res/drawable/dial_base.png"), _base)
            write(os.path.join(mod, "src/main/res/drawable/dial.png"), _dial)
        write(os.path.join(mod, "src/main/res/font/facefont.ttf"), open(os.path.join(ROOT, "fonts", "facefont.ttf"), "rb").read())
        # Bitmap preview: the face-selection UI casts the preview
        # Icon to BitmapDrawable and crashes on vector drawables.
        write(os.path.join(mod, "src/main/res/drawable/preview.png"), preview_png(slug, is_digital, accent))
        stale_preview = os.path.join(mod, "src/main/res/drawable/preview.xml")
        if os.path.exists(stale_preview): os.remove(stale_preview)
        if SPEC[slug]["mode"] in ("analog", "hybrid") or slug == "weave":
            _spec = SPEC[slug]
            for name, w, h, c, ol in [("hour_hand", _spec.get("hw", 22), _spec.get("hour_len", 165) + _spec.get("hour_tail", 15), _spec["hh"], _spec.get("outline_h", False)), ("minute_hand", _spec.get("mw", 16), _spec.get("min_len", 195) + _spec.get("min_tail", 20), _spec["mh"], _spec.get("outline_m", False)), ("second_hand", _spec.get("sw", 6), _spec.get("sec_len", 205) + _spec.get("sec_tail", 35), "#FFFFFFFF", False)]:
                if name == "second_hand" and _spec.get("sec_style") == "dot":
                    blob = dot_hand_png(w, h, "#FFFFFFFF")
                elif slug == "abstract" and name == "hour_hand":
                    blob = segment_hand_png(w, h, c, (_spec["hour_len"] - _spec["hour_gap"]) / max(h, 1))
                elif slug == "abstract" and name == "minute_hand":
                    blob = segment_hand_png(w, h, c, (_spec["min_len"] - _spec["min_gap"]) / max(h, 1))
                elif _spec.get("flavor_opts") and name == "hour_hand":
                    blob = hand_png(w, h, "#FFFFFFFF", ol)
                else:
                    blob = hand_png(w, h, c, ol)
                write(os.path.join(mod, f"src/main/res/drawable/{name}.png"), blob)
                stale = os.path.join(mod, f"src/main/res/drawable/{name}.xml")
                if os.path.exists(stale): os.remove(stale)
        if slug == "colorform":
            for _v in range(10):
                write(os.path.join(mod, f"src/main/res/drawable/digit_{_v}.png"), digit_bitmap(_v))
        if slug == "ink":
            for _fi in range(10):
                write(os.path.join(mod, f"src/main/res/drawable/ink_anim_{_fi}.png"), ink_frame_png(_fi))
        if slug == "chronograph":
            write(os.path.join(mod, "src/main/res/drawable/subdial_hand.png"), subdial_hand_png())
        if slug == "corsa":
            write(os.path.join(mod, "src/main/res/drawable/sec_ring.png"), sec_ring_png())
            write(os.path.join(mod, "src/main/res/drawable/sec_bezel.png"), sec_bezel_png())
            write(os.path.join(mod, "src/main/res/drawable/hour_disc.png"), hour_disc_png())
        gname = "watch-faces-" + slug.replace("_", "")
        write(os.path.join(mod, "AGENTS.md"),
              f"# AGENTS.md \u2014 watch-faces/{slug}/ (':{gname}')\n\n> Resource-only Watch Face Format face. Global rules in root `AGENTS.md` apply.\n\n- WFF v4 (Wear OS 6/API 36), `android:hasCode=\"false\"`, no code/service.\n- Package `{pkg}`: Watch Face Push faces for the Watch app (`com.vayunmathur.watch`) must be named `<client>.watchfacepush.<name>`; the Watch app pushes it via Watch Face Push; standalone `adb install` also works.\n- Face definition: `src/main/res/raw/watchface.xml`; metadata: `src/main/res/xml/watch_face_info.xml`; dial in `res/drawable/bg.png`, bitmap `res/drawable/preview.png`.\n- Signing/build types mirror `common-conventions-app` without applying it (dev is debug-signed, release needs the `RELEASE_*` properties, version from root `version.txt`).\n- Regenerate from `watch-faces/generate_wff.py`; verify with official wff-validator v4 + the Push validator (`watch-faces/apks/README.md`) + `./gradlew :{gname}:assembleDev :{gname}:lintVitalRelease`. The validated APK and its token live in `watch-faces/apks/`.\n")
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
