# Watch Face Format (WFF) faces

Resource-only WFF replacements for the Watch app's faces. Each face is
its own APK, as the format requires; the conduit app (`:watch:wear`)
keeps its legacy Jetpack faces until the WFF APKs are verified on a
Wear OS 6 device (see "Blocker" below).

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
  plus `Category`/`Editable` used here. Preview drawables are this
  repo's own existing `face_*_preview` vectors, copied per face.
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

- `generate_wff.py` — generator; owns the face table (slug, label,
  digital/analog, accent) mirroring `watch-wear` `WatchFaceSpec`.
  Regenerate: `python3 watch-faces/generate_wff.py`
- `validate_wff.py` — parses every `watchface.xml`, checks manifest
  contract, referenced hand/preview resources exist, labels match.
- `<slug>/` — one resource-only module per face
  (`:watch-faces-<slug with underscores removed>`,
  applicationId `com.vayunmathur.watch.face.<slug>`; `abstract` uses
  `…face.abstractface` because `abstract` is a Java keyword).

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

Install all 34 faces to the watch through the repo installer (release
by default, like every install; use `./install dev --device=watch …`
for the debug-signed dev variant):

```
./install --device=watch \
  watch-faces-analog watch-faces-pilot watch-faces-concentric \
  watch-faces-digitalbold watch-faces-modular watch-faces-analogarcs \
  watch-faces-analogbold watch-faces-pilotbold watch-faces-adventure \
  watch-faces-field watch-faces-expedition watch-faces-pacific \
  watch-faces-chronograph watch-faces-vista watch-faces-largescale \
  watch-faces-boldutility watch-faces-reveal watch-faces-prime \
  watch-faces-corsa watch-faces-rotation watch-faces-create \
  watch-faces-active watch-faces-bedtime watch-faces-downtime \
  watch-faces-school watch-faces-track watch-faces-timeintime \
  watch-faces-abstract watch-faces-artsculture watch-faces-colorform \
  watch-faces-shapes watch-faces-ink watch-faces-weave watch-faces-curry
```

Faces are watch-only, so `./install` never includes them in `all`
(a phone cannot install an `android.hardware.type.watch` APK); they
are installed only when named explicitly, as above.

## Per-face migration status and deltas

All 34 faces are generated, XSD-validated (v4) and assemble. Looks
are preserved at the level WFF primitives express: black background,
white ticks/numerals/hands, per-face accent colour, digital
`hh:mm` + weekday/date (+ seconds where the legacy face showed
them), concentric/reveal/corsa progress arcs via Transform.

Approximations (legacy Canvas-only effects WFF cannot express):
Pilot's triangle marker becomes an accent dot; Chronograph subdials,
Pacific waves, Vista hills, Track ovals, School rainbow ring,
Colorform rainbow arcs, Shapes/Ink/Weave/Abstract/Create parametric
patterns and Curry/Bedtime decorations are reduced to the shared
tick/numeral/arc + hands/digital treatment in that face's accent.
Arts & Culture and Create remain static/parametric redraws, as
before. Each module's `watchface.xml` header names its accent/layout.

## Blocker for full replacement (why legacy Jetpack faces remain)

WFF faces have no `WallpaperService` component, so the existing
catalogue path cannot enumerate them: `WatchFacesBridge` (watch) and
`FacePreviews` (phone) key faces by wallpaper-service component /
service simple class name, and `FacePickerOpener` preselects by
live-wallpaper component. Removing the 34 Jetpack services from
`:watch:wear` before reworking enumeration/preselection around WFF
package discovery (format-version property + `watch_face_info.xml`)
— which can only be confirmed against the Wear OS 6 picker on a
device, and this task forbids device installs — would break the
phone/watch catalogue and picker. Next step: on-device check of how
Wear OS 6 enumerates these APKs, then adapt `WatchFaceCatalogueCheck`
/ bridge to WFF packages, then delete `WatchFaceServices.kt`,
renderers and the `androidx.wear.watchface` dependency.
