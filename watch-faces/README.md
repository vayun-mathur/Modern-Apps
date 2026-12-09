# Watch Face Format (WFF) faces

Resource-only WFF faces for the Watch app, one APK per face as the
format requires. Delivery is through the Watch Face Push API in the
Watch app (`:watch:wear`), not standalone installation: each package
is `com.vayunmathur.watch.watchfacepush.<name>`, the validated APKs
and their Push validation tokens live in `apks/`, and the Watch app
bundles that directory as assets and pushes faces on-device. The
Jetpack faces in `:watch:wear` remain the catalogue/picker faces;
pushed faces join the system carousel once pushed.

## Contract used (evidence, fetched 2026-12-06)

Sources: https://developer.android.com/training/wearables/wff (and its
`/setup`, `/build`, `/time`, `/text`, `/groups`, `/images`,
`/complications`, `/expressions`, `/ambient` pages, read as `.md.txt`),
the official samples `android/wear-os-samples` `WatchFaceFormat/
SimpleDigital` + `SimpleAnalog`, and the official XSD/validator in
`google/watchface` `third_party/wff` (validator built from source and
run against every face here).

- One face per APK. Face bundles are resource-only and must be
  separate from an app-logic bundle: manifest `<application
  android:hasCode="false" android:label="@string/watch_face_name">`
  with **no service class at all** (samples' manifests contain no
  `<service>`). The earlier assumption of one `WatchFaceService` per
  face, or meta-data pointing at `res/raw/watchface.xml`, is not the
  WFF contract.
- Version: `<property android:name="com.google.wear.watchface.format.version"
  android:value="4"/>` — WFF 4 = Wear OS 6 / API 36 (1=OS4/33,
  2=OS5/34, 3=OS5.1/35, 4=OS6/36). Modules set `minSdk/targetSdk 36`.
- Face definition: `res/raw/watchface.xml`, root
  `<WatchFace width="450" height="450">` with `<Metadata
  key="CLOCK_TYPE" …/>`, `<Metadata key="PREVIEW_TIME" …/>` and one
  `<Scene backgroundColor="#FF000000">`. Per-size variants would go
  in `res/xml/watch_face_shapes.xml` + extra `res/raw/*.xml`; not
  needed here (faces scale from 450).
- Metadata/preview: `res/xml/watch_face_info.xml` with
  `<Preview value="@drawable/preview"/>` (only required element),
  plus `Category`/`Editable` used here. `preview.png` is rendered
  ONLY by `xml_preview.py` (`render_preview_from_xml(slug,
  sample_complications=True)`, imported by `generate_wff.py`), which
  interprets the face's own `res/raw/watchface.xml` at `PREVIEW_TIME`
  10:09:36 (THU 24 MAY, default configuration) with stock sample
  complications (`STOCK_SAMPLES`) populated — the preview is the live
  XML face by construction, never hand-drawn per face.  On-device,
  every `ComplicationSlot` defaults to `EMPTY` and renders nothing
  when no provider is assigned (`xml_preview.py --empty --out-dir`
  renders the EMPTY state for audits); `bg.png`/`dial*.png` carry the
  dial's own art straight through every slot zone (rim arcs, tick
  rings, gradients and texture continue uninterrupted; no baked
  disc/ring/arc label/bulb interior, and no cleared black disc
  either — `audit_bg_slots.py` checks that no slot zone contains a
  disc outline), and each slot's disc/track/icon/text geometry
  lives only inside its `<Complication>` layouts, so an assigned
  provider renders the bulb as designed on top of the dial.  Where
  the stock face is itself element-based (e.g. Active: black
  background, a Clock fill-rect pill, bulbs and rim arcs), those
  visuals are WFF elements (`PartDraw`/`PartText`/`Complication`),
  not bg paint; `bg.png` is used only where the stock face uses a
  bitmap asset or a genuinely painted dial.
- Elements used (all XSD-validated v4): `DigitalClock/TimeText`
  (`format="hh:mm"`, `hourFormat="SYNC_TO_DEVICE"`), `AnalogClock`
  with `HourHand/MinuteHand/SecondHand resource="*_hand"` (own vector
  hand drawables, pivot ratios from the sample), `PartText/Text/Font`
  with `Template/Parameter` expressions (`[DAY_OF_WEEK_S]`, `[DAY_Z]`,
  `[SECOND_Z]`), `PartDraw` `Line` ticks (coordinates computed by the
  generator), `Ellipse`, and dynamic `Arc` via a static `endAngle`
  plus `<Transform target="endAngle" value="[…]"/>` (Arc angles are
  plain floats in the XSD; expressions only via Transform).
  Ambient: second hands carry `<Variant mode="AMBIENT" target="alpha"
  value="0"/>`. No `ComplicationSlot`s: the legacy faces had none.
- Build validation: Gradle builds in the samples check validity with
  the official validator. No validator binary/jar exists in the
  owner's SDK (`~/Android/Sdk`, checked 2026-12-06), so validation
  here is: (1) official `wff-validator.jar` (built from
  google/watchface) run externally — all 34 pass v4; (2)
  `validate_wff.py` structural checks in-repo; (3) `aapt2` via
  `:watch-faces-*:assembleDev` + `:watch-faces-*:lintVitalRelease`.

## Layout

- `generate_wff.py` — generator; owns the face table, the
  per-face `SPEC` layouts (dial background rendered to
  `res/drawable/bg.png`, hand colours/shapes, digital text layout,
  complication slots) copied from the stock Create Watch Face
  (rwf) previews/definitions, the per-face font-instance table
  (`FACE_FONT_INSTANCES`: stock font name + wght/wdth/ROND/opsz
  per face), and our own artwork. It instances + subsets
  `fonts/facefont-<face>.ttf` from the variable Google Sans Flex
  when that source is present (stock font files are never copied;
  Bold/Clock needs are Flex instances, e.g. Bold → wght700/ROND0),
  and emits each face's font as its module `res/font/facefont.ttf`.
  Regenerate: `python3 watch-faces/generate_wff.py`
- `validate_wff.py` — parses every `watchface.xml`, checks manifest
  contract, referenced hand/preview resources exist, labels match.
- `<slug>/` — one resource-only module per face
  (`:watch-faces-<slug with underscores removed>`,
  applicationId `com.vayunmathur.watch.watchfacepush.<name>`;
  `abstract` uses `…watchfacepush.abstractface`).
- `apks/` — the validated APK per face plus `tokens.json` (Push
  validation token per APK file); see `apks/README.md`. This
  directory is bundled into `:watch:wear` as assets.

## Signing, build types and install

The generated `build.gradle.kts` files mirror `common-conventions-app`
without applying it (that convention would pull Compose, Kotlin and KSP
into a `hasCode=false` module): only `dev` and `release` build types
ship (`debug` variants disabled, neither `dev` nor `release` is
debuggable), `dev` is initialised from `release` and signed with the
AGP `debug` signing config, and `release` is signed with the repo's
release config when the `RELEASE_STORE_FILE`, `RELEASE_STORE_PASSWORD`,
`RELEASE_KEY_ALIAS` and `RELEASE_KEY_PASSWORD` properties are set —
otherwise release builds fail in `verifyReleaseSigning`, exactly like
every other app. No new keystore exists. `versionCode`/`versionName`
come from the root `version.txt` (not a hardcoded `1`/`"1.0"`), and
`-PversionCodeOverride` is honoured, so `./install`'s on-device
version probe and byte-identical (size + SHA-256) skip work as for any
other app.

Delivery: faces are added only from the phone Watch app ("Add a
watch face"), which sends the face to `WatchFacePushInstaller`
(`:watch:wear`); it adds the bundled APK through
`WatchFacePushManager.addWatchFace` with the token from
`apks/tokens.json` (or updates the existing slot for that
package). The watch gives this app one Push slot, so adding a face
replaces the previously pushed non-active face. The same APKs also
work installed standalone (`adb install`), which puts every face
in the carousel at once. Faces are watch-only, so `./install`
never includes them in `all`.

## Per-face migration status and deltas

All 34 faces are generated, Push-validated (all checks pass) and
assemble. Each face reproduces its stock layout: a rendered dial
background (`bg.png`: ticks, numerals, rings, subdials, art
shapes, arc text), matching hand shapes/colours or digital text
layout (single, stacked or split hour/minute), and complication
slots where the stock face shows data.  All slots default to
EMPTY on-device: an unassigned slot renders nothing until a user
assigns a provider, while shipped `preview.png` renders the face's
own `watchface.xml` with stock sample complications populated, and
an assigned provider renders the slot's own disc/track/icon/text
layout on a dial whose own art continues through its slot zones.

Every face ships its own Google Sans Flex instance (OFL —
`fonts/facefont-<face>.ttf`, generated by `ensure_face_fonts()` in
`generate_wff.py` from the variable font: the face's stock wght/
wdth/ROND/opsz axes from the Koru CSS, Jan typeface assignments and
APK font filenames, subset to printable ASCII + a few punctuation
glyphs), applied to every text element and to the PIL preview/bg
(the same instance in both). One instance per face: secondary
stock fonts (concentric's minute Clock-600, mode faces' arc text,
700-weight complication text) share it on device.
Digital Bold, Create and Colorform colour each digit
individually (digit extraction via WFF arithmetic, with
12/24-hour conditions); Prime renders the time as words
("Ten Oh Nine") via WFF conditions; data circles are real
complication slots (split text/image layouts, sensible default
providers) or live built-in sources (`[HEART_RATE]`,
`[SECOND_Z]`), quadrant arcs on Modular/Active/Bold
Utility/Concentric are ranged-value arc slots, and Adventure
exposes its seven stock colours as a `ColorConfiguration`.
Slots accept every complication type (SHORT_TEXT, LONG_TEXT,
MONOCHROMATIC_IMAGE, SMALL_IMAGE, PHOTO_IMAGE, RANGED_VALUE)
with a layout per type, and every face that offers slots,
colours or layouts is `Editable`, so the system editor can
swap providers and styles like the stock faces.

Colour flavours: Analog, Pilot, Pacific and Analog Bold split
the dial into a fixed base layer plus a white accent layer the
device tints from a `ColorConfiguration` (hour hand, second
hand and centre follow the same option); Bedtime, Downtime and
School tint their time, slot text and per-letter rotated mode
arc text the same way. Layout options: Reveal offers Linear
and Stacked, Create offers Stacked and Horizontal, and Weave
offers Digital and Analog, each a `ListConfiguration`.
Concentric's minute/second rings, Corsa's hour disc and
seconds ring, Chronograph's three subdial needles and
Rotation's hand-carried text all move live via `Transform`;
Adventure's perimeter labels are curved `BoundingArc`
complication slots. Ambient mode hides second hands, dims
hands and text, and Arts & Culture swaps its arc clocks for a
stacked ambient clock.

Remaining deltas (verified over four audit loops against the
stock code and the WFF v4 schema): Chronograph's stopwatch
mode, Reveal's tap-to-reveal and other tap interactions have
no WFF event source; Create's editor and Arts & Culture's
info overlay have no WFF equivalent; Expedition's compass and
world-time styles need data sources WFF does not expose, as
does Bedtime's next-alarm time; the exact stock flavour
palettes and style/layout variants for faces whose options
change complication-slot counts (Bold Digital, Track, Modular,
Active) cannot be expressed, because slots cannot be
conditional; and faces whose stock design mixes several font
instances (Concentric, the mode faces, complication text) ship
their primary Clock instance only.

## Why the Jetpack faces remain

WFF faces have no `WallpaperService` component, so the catalogue
path cannot enumerate them: `WatchFacesBridge` (watch) and
`FacePreviews` (phone) key faces by wallpaper-service component /
service simple class name, and `FacePickerOpener` preselects by
live-wallpaper component. The Jetpack services therefore remain the
catalogue/picker faces in `:watch:wear`; Watch Face Push is the
WFF delivery path, managed per-app through
`WatchFacePushInstaller` (list/add/update/remove/set-active only
affect faces this app pushed).
