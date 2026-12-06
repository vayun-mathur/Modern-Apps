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
import math, os, shutil, struct, sys, zlib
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
def pt(cx, cy, r, deg):
    a = math.radians(deg - 90); return cx + r * math.cos(a), cy + r * math.sin(a)
def ticks(color="#FFFFFFFF"):
    out = []
    for m in range(60):
        major = m % 5 == 0
        x1, y1 = pt(225, 225, 216, m * 6); x2, y2 = pt(225, 225, 216 - (27 if major else 13), m * 6)
        out.append(f'<Line startX="{x1:.1f}" startY="{y1:.1f}" endX="{x2:.1f}" endY="{y2:.1f}"><Stroke color="{color}" thickness="{5 if major else 2}" cap="ROUND"/></Line>')
    return '<PartDraw x="0" y="0" width="450" height="450">' + "".join(out) + '</PartDraw>'
def numerals(labels, dist=145, size=44, color="#FFFFFFFF"):
    out = []
    for label, hour in labels:
        x, y = pt(225, 225, dist, hour * 30)
        out.append(f'<PartText x="{x-40:.0f}" y="{y-25:.0f}" width="80" height="50"><Text align="CENTER"><Font family="SYNC_TO_DEVICE" size="{size}" weight="BOLD" color="{color}"><![CDATA[{label}]]></Font></Text></PartText>')
    return "".join(out)
def hands(accent):
    return (f'<AnalogClock x="0" y="0" width="450" height="450">'
            f'<HourHand resource="hour_hand" x="215" y="50" width="20" height="190" pivotX="0.5" pivotY="0.92105263157"/>'
            f'<MinuteHand resource="minute_hand" x="217" y="25" width="16" height="220" pivotX="0.5" pivotY="0.9"/>'
            f'<SecondHand resource="second_hand" x="221" y="15" width="8" height="245" pivotX="0.5" pivotY="0.85714285714" tintColor="{accent}"><Variant mode="AMBIENT" target="alpha" value="0"/></SecondHand></AnalogClock>'
            f'<PartDraw x="219" y="219" width="12" height="12"><Ellipse x="0" y="0" width="12" height="12"><Fill color="{accent}"/></Ellipse></PartDraw>')
def digital(size=110, y=150):
    return (f'<DigitalClock x="0" y="0" width="450" height="450"><TimeText format="hh:mm" hourFormat="SYNC_TO_DEVICE" align="CENTER" x="25" y="{y}" width="400" height="130"><Font family="SYNC_TO_DEVICE" size="{size}" weight="BOLD" color="#FFFFFFFF"/></TimeText></DigitalClock>')
def datetext(y=330, size=30, color="#FFBDC1C6"):
    return (f'<PartText x="75" y="{y}" width="300" height="50"><Text align="CENTER"><Font family="SYNC_TO_DEVICE" size="{size}" color="{color}"><Template><![CDATA[%s %s]]><Parameter expression="[DAY_OF_WEEK_S]"/><Parameter expression="[DAY_Z]"/></Template></Font></Text></PartText>')
def arc(w, start, end, color, thick=14):
    transform = f'<Transform target="endAngle" value="{end}"/>' if "[" in str(end) else ""
    return (f'<PartDraw x="{225-w//2}" y="{225-w//2}" width="{w}" height="{w}"><Arc centerX="{w/2}" centerY="{w/2}" width="{w}" height="{w}" startAngle="{start}" endAngle="360">{transform}<Stroke color="{color}" thickness="{thick}" cap="ROUND"/></Arc></PartDraw>')
def watchface(slug, digital_face, accent):
    if slug == "concentric":
        scene = (arc(414, 0, "([HOUR_0_11]*3600+[MINUTE]*60+[SECOND])*0.00833333", "#FFFFFFFF")
                 + arc(342, 0, "([MINUTE]*60+[SECOND])*0.1", accent) + arc(270, 0, "[SECOND]*6", "#FF80868B")
                 + digital(84, 175) + datetext(285, 26))
    elif digital_face:
        scene = digital(96 if slug == "modular" else 110) + datetext()
        if slug in ("digital_bold", "bold_utility", "modular"):
            scene += (f'<PartText x="150" y="285" width="150" height="45"><Text align="CENTER"><Font family="SYNC_TO_DEVICE" size="34" weight="BOLD" color="{accent}"><Template><![CDATA[:%s]]><Parameter expression="[SECOND_Z]"/></Template></Font></Text></PartText>')
        if slug in ("reveal", "corsa"):
            scene = arc(414, 0, "[MINUTE]*6+[SECOND]*0.1", accent, 20) + scene
    else:
        scene = ticks()
        if slug in ("pilot", "pilot_bold"):
            scene += numerals([("12", 0), ("3", 3), ("6", 6), ("9", 9)], size=52)
            scene += f'<PartDraw x="205" y="35" width="40" height="40"><Ellipse x="0" y="0" width="40" height="40"><Fill color="{accent}"/></Ellipse></PartDraw>'
        elif slug in ("analog_bold", "field", "large_scale"):
            scene += numerals([(str(h), h % 12) for h in range(1, 13)], size=56 if slug == "large_scale" else 34)
        elif slug in ("adventure", "expedition"):
            scene += numerals([("N", 0), ("E", 3), ("S", 6), ("W", 9)], dist=150, size=36)
        elif slug in ("analog_arcs", "active", "curry"):
            scene += arc(414, 0, "([HOUR_0_11]*3600+[MINUTE]*60+[SECOND])*0.00833333", "#FFFFFFFF") + arc(350, 0, "([MINUTE]*60+[SECOND])*0.1", accent)
        scene += hands(accent)
        if slug not in ("pilot", "pilot_bold"):
            scene += datetext(315, 26)
    clock = "DIGITAL" if digital_face else "ANALOG"
    return (f'<?xml version="1.0"?>\n<!-- Original WFF redraw of the {slug} face; accent {accent}, {"digital" if digital_face else "analog"} layout from WatchFaceSpec. -->\n'
            f'<WatchFace width="450" height="450">\n  <Metadata key="CLOCK_TYPE" value="{clock}"/>\n  <Metadata key="PREVIEW_TIME" value="10:08:32"/>\n  <Scene backgroundColor="#FF000000">\n{scene}\n  </Scene>\n</WatchFace>\n')
def hand_png(w, h, color):
    # Filled triangle (tip at top-centre, base at bottom), transparent
    # elsewhere. PNG drawables, not vectors: the Watch Face Push
    # memory-footprint validator measures hand assets as bitmaps and
    # does not find vector drawables. 2x pixels for sharpness.
    scale = 2
    w, h = w * scale, h * scale
    r, g, b = (int(color[i:i + 2], 16) for i in (3, 5, 7))
    raw = b""
    for y in range(h):
        raw += b"\x00"
        half = (y / h) * (w / 2)
        for x in range(w):
            inside = abs(x - w / 2) <= half
            raw += bytes((r, g, b, 255)) if inside else b"\x00\x00\x00\x00"
    def chunk(tag, data):
        c = struct.pack(">I", len(data)) + tag + data
        return c + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)
    png = (b"\x89PNG\r\n\x1a\n"
           + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0))
           + chunk(b"IDAT", zlib.compress(raw))
           + chunk(b"IEND", b""))
    return png
def _font(size, bold=True):
    from PIL import ImageFont
    names = [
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
    draw.line([cx, cy, cx + length * math.cos(a), cy + length * math.sin(a)], fill=fill, width=width)

def preview_png(slug, is_digital, accent):
    # Bitmap preview (res/drawable/preview.png). It must be a bitmap,
    # not a vector: the Wear OS face-selection UI loads the preview
    # as an Icon and casts it to BitmapDrawable, crashing on vectors.
    # Renders the face at PREVIEW_TIME 10:08:32, Sun 06.
    from PIL import Image, ImageDraw
    img = Image.new("RGBA", (450, 450), (0, 0, 0, 255))
    d = ImageDraw.Draw(img)
    acc, white, gray = _rgba(accent), (255, 255, 255, 255), (189, 193, 198, 255)
    cx = cy = 225
    if slug == "concentric":
        for r, frac, col in [(186, 0.84, white), (153, 0.14, acc), (121, 0.53, (128, 134, 139, 255))]:
            d.arc([cx - r, cy - r, cx + r, cy + r], -90, 270, fill=(66, 66, 66, 255), width=12)
            d.arc([cx - r, cy - r, cx + r, cy + r], -90, -90 + 360 * frac, fill=col, width=12)
        _center_text(d, (cx, cy - 10), "10:08", _font(76), white)
        _center_text(d, (cx, cy + 62), "Sun 06", _font(26, False), gray)
    elif is_digital:
        if slug in ("reveal", "corsa"):
            d.arc([18, 18, 432, 432], -90, -90 + 360 * 0.14, fill=acc, width=18)
        _center_text(d, (cx, 165), "10:08", _font(104), white)
        if slug in ("digital_bold", "bold_utility", "modular"):
            _center_text(d, (cx, 292), ":32", _font(42), acc)
        _center_text(d, (cx, 352), "Sun 06", _font(30, False), gray)
    else:
        for m in range(60):
            major = m % 5 == 0
            a = math.radians(m * 6 - 90)
            r1, r2 = 216 - (27 if major else 13), 216
            d.line([cx + r1 * math.cos(a), cy + r1 * math.sin(a),
                    cx + r2 * math.cos(a), cy + r2 * math.sin(a)],
                   fill=white, width=5 if major else 2)
        if slug in ("analog_arcs", "active", "curry"):
            d.arc([18, 18, 432, 432], -90, 212, fill=white, width=10)
            d.arc([50, 50, 400, 400], -90, 140, fill=acc, width=10)
        if slug in ("pilot", "pilot_bold"):
            for label, hour in [("12", 0), ("3", 3), ("6", 6), ("9", 9)]:
                a = math.radians(hour * 30 - 90)
                _center_text(d, (cx + 140 * math.cos(a), cy + 140 * math.sin(a)), label, _font(52), white)
            d.ellipse([205, 35, 245, 75], fill=acc)
        elif slug in ("analog_bold", "field", "large_scale"):
            for h in range(1, 13):
                a = math.radians((h % 12) * 30 - 90)
                _center_text(d, (cx + 145 * math.cos(a), cy + 145 * math.sin(a)), str(h),
                             _font(54 if slug == "large_scale" else 34), white)
        elif slug in ("adventure", "expedition"):
            for label, hour in [("N", 0), ("E", 3), ("S", 6), ("W", 9)]:
                a = math.radians(hour * 30 - 90)
                _center_text(d, (cx + 150 * math.cos(a), cy + 150 * math.sin(a)), label, _font(36), white)
        _hand(d, cx, cy, 304, 95, 14, white)
        _hand(d, cx, cy, 51, 140, 10, white)
        _hand(d, cx, cy, 192, 155, 5, acc)
        d.ellipse([219, 219, 231, 231], fill=acc)
        if slug not in ("pilot", "pilot_bold"):
            _center_text(d, (cx, 340), "Sun 06", _font(26, False), gray)
    import io
    buf = io.BytesIO()
    img.save(buf, format="PNG")
    return buf.getvalue()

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
        write(os.path.join(mod, "src/main/res/xml/watch_face_info.xml"),
              '<?xml version="1.0" encoding="utf-8"?>\n<WatchFaceInfo>\n    <Preview value="@drawable/preview" />\n    <Category value="CATEGORY_EMPTY" />\n    <Editable value="false" />\n</WatchFaceInfo>\n')
        write(os.path.join(mod, "src/main/res/raw/watchface.xml"), watchface(slug, is_digital, accent))
        # Bitmap preview: the face-selection UI casts the preview
        # Icon to BitmapDrawable and crashes on vector drawables.
        write(os.path.join(mod, "src/main/res/drawable/preview.png"), preview_png(slug, is_digital, accent))
        stale_preview = os.path.join(mod, "src/main/res/drawable/preview.xml")
        if os.path.exists(stale_preview): os.remove(stale_preview)
        if not is_digital:
            for name, w, h, c in [("hour_hand", 20, 190, "#FFFFFFFF"), ("minute_hand", 16, 220, "#FFFFFFFF"), ("second_hand", 8, 245, accent)]:
                write(os.path.join(mod, f"src/main/res/drawable/{name}.png"), hand_png(w, h, c))
                stale = os.path.join(mod, f"src/main/res/drawable/{name}.xml")
                if os.path.exists(stale): os.remove(stale)
        gname = "watch-faces-" + slug.replace("_", "")
        write(os.path.join(mod, "AGENTS.md"),
              f"# AGENTS.md \u2014 watch-faces/{slug}/ (':{gname}')\n\n> Resource-only Watch Face Format face. Global rules in root `AGENTS.md` apply.\n\n- WFF v4 (Wear OS 6/API 36), `android:hasCode=\"false\"`, no code/service.\n- Package `{pkg}`: Watch Face Push faces for the Watch app (`com.vayunmathur.watch`) must be named `<client>.watchfacepush.<name>`; standalone `adb install` of this APK is not the delivery path.\n- Face definition: `src/main/res/raw/watchface.xml`; metadata: `src/main/res/xml/watch_face_info.xml` + `res/drawable/preview.xml`.\n- Signing/build types mirror `common-conventions-app` without applying it (dev is debug-signed, release needs the `RELEASE_*` properties, version from root `version.txt`).\n- Regenerate from `watch-faces/generate_wff.py`; verify with official wff-validator v4 + the Push validator (`watch-faces/apks/README.md`) + `./gradlew :{gname}:assembleDev :{gname}:lintVitalRelease`. The validated APK and its token live in `watch-faces/apks/`.\n")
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
