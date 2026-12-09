# Watch Faces — Stock WCF vs WFF Code-Match Audit

Audit date: 2026-12-08  
Scope: All 34 faces in `watch-faces/` (15 Koru faces from `/tmp/wff2/assets/<dir>/` + Java services; 19 Jan faces from `/tmp/deobf/out/sources/` + `/tmp/deobf-b-resources.txt` + `/tmp/deobf-apk/res/`) compared element-by-element against `watch-faces/<slug>/src/main/res/raw/watchface.xml`.

## Methodology & Policy Notes

- **Coordinate conversion**: All stock geometry is converted to WFF's `450×450` canvas — Jan virtual canvas `192×192` (`×2.34375`), `228×228` (`×1.9737`, e.g. `field`, `track`), `240×240` (`×1.875`, `colorform`); Koru `#unified-view-scaler` `480×480` (`×0.9375`) or `456×456` (`×0.986842`).
- **EMPTY default provider policy**: Per owner policy, all WFF `<ComplicationSlot>`s intentionally default to `defaultSystemProvider="EMPTY"` so unassigned slots render nothing. Stock default providers are documented in inventories for completeness, not flagged as defects.
- **Classifications**:
  - `UNAMBIGUOUS_FIX`: Verified mismatch against stock code that is unambiguously expressible in WFF v4.
  - `WFF_LIMITATION`: Stock behavior not expressible in WFF v4 (tap actions, stopwatch mode, conditional slot counts, custom shaders/canvas effects, unsupported sensors).
  - `UNSURE_KEEP`: Visual approximation or ambiguous trade-off — documented here, left unchanged.

## Executive Summary

- **Faces audited**: 34 / 34 (15 Koru, 19 Jan)
- **Total diff findings**: **531** (`382` `UNAMBIGUOUS_FIX`, `88` `WFF_LIMITATION`, `61` `UNSURE_KEEP`)
- **Severity breakdown**: **35 CRITICAL** (`34` unambiguous), **146 HIGH** (`130` unambiguous), **172 MEDIUM**, **156 LOW**

### Cross-Cutting Systemic Bugs Identified

1. **Broken `GOAL_PROGRESS` expressions (10 faces, 34 slots)**: `abstract`, `analog`, `analog_arcs`, `bold_utility`, `concentric`, `corsa`, `expedition`, `rotation`, `shapes`, `weave` read `[COMPLICATION.RANGED_VALUE_VALUE/MIN/MAX]` inside `<Complication type="GOAL_PROGRESS">` instead of `[COMPLICATION.GOAL_PROGRESS_VALUE]` / `[COMPLICATION.GOAL_PROGRESS_TARGET_VALUE]` (rendering 0% for Steps and other goal complications).
2. **Inverted `COUNTER_CLOCKWISE` `TextCircular` angles (2 faces, 20 labels)**: `chronograph` (15 labels: tachymeter `200..85` and numerals `4,5,7,8`) and `corsa` (5 minute labels `20..40`) have `startAngle < endAngle` with `direction="COUNTER_CLOCKWISE"`, wrapping labels ~336° onto the opposite half of the dial.
3. **Off-center `<AnalogClock>` origin (`analog_bold` & `time_in_time`)**: `analog_bold` (`<AnalogClock x="40" y="40" width="370" height="370">`) and `time_in_time` (`<AnalogClock x="12" y="89" width="272" height="272">`) wrap child hands whose coordinates were already computed in global 450×450 space, shifting all 3 hands off-center by `(+40,+40)` and `(+12,+89)` respectively (hidden in previews because `xml_preview.py`'s `tag_AnalogClock` ignored the container's `x`/`y` offset).
4. **Hardcoded static weekday `"T"`, `"H"`, `"U"` (`colorform`)**: Day-of-week letters are literal strings instead of dynamic `[DAY_OF_WEEK_S]` characters.
5. **Reverted/broken complication widget layouts**: `bold_utility` and `concentric` lost CF1 arc widget fidelity in commit `d1b61afec` (drawing tracks behind `SHORT_TEXT`/`LONG_TEXT`, rendering `TITLE` in `LONG_TEXT`, missing `WeightedStroke`/ambient); `corsa` slot 0 `SHORT_TEXT` has no `<PartText>` at all and slot 1 `SHORT_TEXT` has a broken `RANGED_VALUE` arc + overlapping text; `expedition` `arc0..3` `LONG_TEXT` renders `TITLE` instead of `TEXT` and 24h clock uses `format="hh"`; `shapes` `SHORT_TEXT` overlaps `TITLE` and `TEXT`.
6. **Extra/missing/misplaced complication slots**: `field` replaces built-in `DateStampElement` with an `EMPTY` `ComplicationSlot`; `large_scale` adds an extra simultaneous `toplinear` slot; `colorform` adds an extra complication slot + invented `horizontal` layout; `pilot` (4) and `pilot_bold` (3) omit stock bulb slots; `track` places its bulb at top (`y=66`) instead of bottom and uses non-numeric slot IDs.
7. **Wrong theme palettes / hardcoded mismatched slot colors**: `ink` hardcodes cyan `#78D9EC` slots on the Cloud `#E4E4E4` face; `adventure` uses single-channel `#FF7B78` instead of Thermal's 4-channel palette (`#EB6552/#FFFA86/#FFBAAF/#F99586`) and wrong default colorway; `active` bulb text is `#A8647C` instead of Peony `color-d` `#C0A5FF`; `expedition` and `weave` use generic purple `#FF2B2733` bulb discs; `reveal` uses grey `#CACEDA` progress arcs instead of Semantic `#A8C7FA`; `pacific` hardcodes blue `#1EA2C2F7` discs across themes.
8. **12h leading-zero & date format mismatches**: `downtime`, `school`, `bold_utility`, `colorform`, `curry` drop stock 12h leading zeros (`%02d`), while `modular`, `reveal` (linear), `adventure`, `large_scale`, `vista` add unwanted leading zeros (`h:mm`); `chronograph`, `create`, `curry`, `modular`, `reveal` zero-pad day (`[DAY_Z]` vs `[DAY]`) or omit `<Upper>`.
9. **Ambient mode regressions**: `rotation` overlays a 117px digital clock over analog hands in AOD; `arts_culture` shifts AOD vertical clock off-center and leaves full-color artwork at `alpha=100`; `chronograph` keeps bright Birch dial/bezel at `alpha=120` in AOD; `concentric` keeps outer seconds ring visible in AOD; `create` horizontal AOD renders a stacked clock; `downtime` inverts slot AOD alpha (brighter in AOD); `time_in_time` ambient subdial ring is `alpha=180` vs stock `38`.
10. **Missing `UserConfigurations`**: 21 faces have no `UserConfigurations` (or expose only 4 of 28–65 stock colorways / omit tick styles or layout/seconds toggles).

## Fixes Applied in This Commit (28 Faces)

Only unambiguous, stock-code-verified defects were changed (face-scoped in `res/raw/watchface.xml` + `generate_wff.py`, previews regenerated from XML via `xml_preview.py`). Ambiguous / visual-approximation items (`UNSURE_KEEP`), WFF v4 platform limits (`WFF_LIMITATION`), and large colorway-expansion refactors remain listed in the per-face tables below without changes.

- **Systemic `GOAL_PROGRESS` fix (10 faces, 34 slots)**: Replaced `[COMPLICATION.RANGED_VALUE_*]` transforms inside `<Complication type="GOAL_PROGRESS">` with `[COMPLICATION.GOAL_PROGRESS_VALUE]` / `[COMPLICATION.GOAL_PROGRESS_TARGET_VALUE]` in `abstract`, `analog`, `analog_arcs`, `bold_utility`, `concentric`, `corsa`, `expedition`, `rotation`, `shapes`, `weave` (and `generate_wff.py` helpers).
- **Inverted `COUNTER_CLOCKWISE` `TextCircular` angles (2 faces, 20 labels)**: Swapped `startAngle`/`endAngle` so `startAngle > endAngle` on `chronograph` (15 labels: tachymeter `200..85`, numerals `4,5,7,8`) and `corsa` (5 minute labels `20..40`).
- **Off-center `<AnalogClock>` origin (2 faces)**: Fixed `<AnalogClock>` to `x="0" y="0" width="450" height="450"` in `analog_bold` (was `40,40`) and `time_in_time` (was `12,89`), plus `analogclock()` in `generate_wff.py` and `tag_AnalogClock()` in `xml_preview.py`.
- **`colorform`**: Replaced hardcoded literal `"T"`, `"H"`, `"U"` with dynamic `[DAY_OF_WEEK]` (`1..7`) in stock colors `#FFF47415`/`#FFE4CB16`/`#FFABDF1C`; fixed 12h leading zero (`hh:mm`); added stock ambient fades (`0` pill, `153` date, `102` digits).
- **`corsa`**: Fixed `slotId="0"` `SHORT_TEXT` (missing `<PartText>`) and `slotId="1"` `SHORT_TEXT` (broken `RANGED_VALUE` arc + overlap); unified both slots to stock `C01 Moonstone` (`#1AC4D4E5` disc/track, `#FF889DB3` `288°` arc from `216°`, `#FFF3F4F4` text).
- **`bold_utility` & `concentric`**: Restored stock arc widget layouts on `arc0..3` (removed `#33FFFFFF` track behind `SHORT_TEXT`/`LONG_TEXT`, fixed `LONG_TEXT` `TITLE`→`TEXT`, fit `TextCircular` inside slot diameter, fixed stock `color-c`/`#333333` palette & ambient variants); fixed `bold_utility` 12h leading zero (`%02d`); hid `concentric` `secRing` digits in ambient.
- **`expedition`**: Fixed `exp12`/`exp24` `hourFormat`, `arc0..3` `LONG_TEXT` & tracks & Moss palette, bulbs `0`/`1` `#FF2B2733`→Moss ring & conditional `SHORT_TEXT`, `arc8` stroke (`#4DADC3AD`, 24px), and added 3 AOD seconds ticks (`18°, 30°, 42°`).
- **`weave`**: Replaced `#FF2B2733`/`#FFFFFF` 7px bulbs with Olive (`#FF262D00`, `#4DD2FC00` track, `#FFD2FC00` 11px arc, `#FFF9FEFF` text) + conditional `SHORT_TEXT`; fixed horizontal clock font `148`→`165` and analog `SecondHand` zero tail.
- **`field`**: Replaced fake `ComplicationSlot slotId="datewin"` with native `DateStampElement` (`[DAY_OF_WEEK_S]` + `#33FFBDF8` pill + `[DAY_Z]`); fixed Azalea `#FF51FA`→`#FF79FA`.
- **`large_scale`**: Removed extra simultaneous `toplinear` slot; fixed `x="2"`→`"0"`, `hh:mm`→`h:mm`, `#FFD3FF89`→`#FFC7FF81`.
- **`ink`**: Replaced hardcoded cyan `#78D9EC` across all 4 slots with Cloud `#E4E4E4`; rotated `ink_anim` frames with `[SECOND_MILLISECOND] * 6`; hid `bg.png` glow in ambient.
- **`rotation`**: Removed colliding `rotationAod` 117px digital overlay over analog hands; fixed `minuteHandText` to uppercase `[DAY_OF_WEEK_F]` + `[DAY]`; fixed 12 index ticks `#FF2B364C`→`#FF90B6FF`; added conditional `SHORT_TEXT` layout.
- **`shapes`, `abstract`, `analog`, `analog_arcs`**: Fixed `SHORT_TEXT` overlaps/reversals and stock tinted discs (`#1EEA4335`, `#1E949494`, `#1EA2C2F7`, `#1EB0E4EC`); fixed `analog_arcs` arc `LONG_TEXT` `TITLE`→`TEXT`; hid `shapes` center dot in ambient.
- **`arts_culture`**: Centered `artsAmbient` vertical clock (`x=45, w=360, size=211`) and hid artwork (`alpha=0`) in ambient.
- **`active`**: Fixed Peony `color-d` bulb text `#FFA8647C`→`#FFC0A5FF` (157 occurrences).
- **`bedtime`, `downtime`, `school`**: Fixed `bedtime` Vermillion `#FFFA3D5F` (alpha 230/204) + size `132`→`120`; fixed `downtime` & `school` 12h leading zeros (`%02d`) and mode arc diameter `296`→`263`; fixed `downtime` slot AOD alpha inversion (`128`/`128`).
- **`reveal` & `modular`**: Fixed Semantic palette (`reveal` arc `#FFA8C7FA`, disc `#33919EB5`, stacked clock `48`→`56`; `modular` `#FFC2C6D2`, `#FFA8C7FA`, `#33919EB5`).
- **`create`**: Removed extraneous `sparkle` `PartImage`; fixed `createGrp4` horizontal AOD clock.
- **`track`**: Fixed stacked hour `x=173`→`164`, minute `x=156`→`159`, `trackRight` `#FFDEFFCE`→`#FFBDBDC5`.
- **`time_in_time`, `analog_bold`, `digital_bold`, `vista`, `chronograph`**: Fixed `time_in_time` ambient subdial ring `alpha=180`→`38`, ambient center dot hiding, second hand `#FFEF8FBD`; `analog_bold` Flamingo `#FFDD56E9`; `digital_bold` Option 0 label `"Bubble Gum"`→`"Pomelo"`; `vista` `hh:mm`→`h:mm`; `chronograph` `[DAY_Z]`→`[DAY]`.

## Schema Completeness Re-Audit (N28, 2026-12-08)

Every `WFF_LIMITATION` row and every face's `UserStyleSchema` was re-verified against the official WFF v4 XSDs (`/tmp/xsd4/4/`), WFF v5 diff (`/tmp/wffxsd/watchface-main/third_party/wff/specification/documents/5/`), official docs (`/tmp/wff-docs/`), and stock `rwf.apk` XMLs.

### Expressible Items Implemented in N28
- **Full `UserStyleSchema` option-for-option parity across all 34 faces**:
  - Added missing `ColorConfiguration`s (6 faces): `abstract` (51 `all_colorway`, def `Graphite`), `ink` (35 `four_colorway`, def `Cloud`, incl. `ink_anim_*` `tintColor`), `large_scale` (51 `all_colorway`, def `Spring`), `rotation` (41 `rotation_colorway`, def `Skyrise`), `shapes` (7 `shapes_colorway`, def `Default`), `time_in_time` (35 `four_colorway`, def `Bubble Gum`).
  - Expanded truncated `ColorConfiguration`s (10 faces): `adventure` (14→42 `adventure_colorway`), `analog` (4→51 `all_colorway`, def `Ocean`), `analog_bold` (4→35 `four_colorway`, def `Flamingo`, stock 0.65× numeral alpha `166`), `chronograph` (5→68 `chronograph_colorway`), `corsa` (8→64 `koru_default_colorway`), `expedition` (7→64 `koru_default_colorway`), `pilot` (4→35 `four_colorway`), `pilot_bold` (4→35 `four_colorway`), `prime` (4→35 `four_colorway`), `weave` (8→28 `tubes_colorway`).
  - Fixed single-option mode color names to match stock XML: `downtime` (`Jade`→`Algae`), `school` (`Marigold`→`Melon`).
  - Removed invented non-stock `layout` (`horizontal`) and unused `ComplicationSlot` from `colorform` (`watch_face_pride` has no `UserStyleSchema` or slots; `Editable="false"`).
- **Missing `BooleanConfiguration`s & Condition-switched non-slot elements**:
  - `pacific`: added `BooleanConfiguration id="showSeconds"` (`TRUE`) and `ListConfiguration id="layout"` (`Markers`, `Date`, `Numerals I`, `Numerals II`, `Info`) mirroring stock `jqo`/`jqq`/`jqs`/`jqu`/`jqv`.
  - `reveal`: added `BooleanConfiguration id="showSeconds"` (`TRUE`) and `BooleanConfiguration id="showDate"` (`TRUE`).
  - `bold_utility`: added `ListConfiguration id="layout"` (`Simple Date Arcs` [def], `Simple Arcs`) sharing the exact same 4 corner arc slots and switching the non-slot date + stacked clock geometry per `boldutility20/main.css`.
  - `reveal` & `modular`: added `[LANGUAGE_TEXT_DIRECTION] == 1` (`sourceType.xsd:109`) `<Condition>` flipping `#day` text alignment (`START` vs `END`) for RTL locales.
  - `concentric` & `corsa`: upgraded second ring rotation to smooth `SweepSecondHand` via `([SECOND] + [MILLISECOND] / 1000) * 6` (`sourceType.xsd:23,24`).

### Verified Genuine WFF v4 Spec Limitations (Exact Citations)
1. **Slot-count-switching & slot-repositioning layouts** (`active`, `adventure`, `bold_utility` [0/1/7-slot layouts], `concentric`, `modular`, `expedition`, `field`, `large_scale`, `digital_bold`, `corsa`, `chronograph`, `arts_culture`, `analog_arcs`, `analog_bold` [Info I/II/IV], `create`, `weave`, `track`, `rotation`, `pilot`, `pilot_bold`, `pacific`):
   - `documents/4/sceneElement.xsd:33-48`: `<ComplicationSlot minOccurs="0" maxOccurs="8"/>` is allowed **only** as a direct child of `<Scene>`, capped at 8 slots total (hard-blocking `active`'s 9-slot `Plus` layout and `analog_arcs`'s 11 distinct slots).
   - `documents/4/userConfiguration/listConfigurationElement.xsd:23-39`, `booleanConfigurationElement.xsd:23-39`, `common/conditionElement.xsd:27-35`, `group/groupElement.xsd:44-63`: none of `ListOption`, `BooleanOption`, `Condition`/`Compare`/`Default`, or `Group` permit `<ComplicationSlot>` as a child.
   - `documents/4/complication/complicationSlotElement.xsd:35-56`: `<ComplicationSlot>` allows only `DefaultProviderPolicy`, `BoundingShape`, `Complication`, `Variant`, `ScreenReader` — no `<Transform>` (cannot reposition `x`/`y`/`width`/`height` across layouts) and no `<Condition>` on the slot itself.
   - `documents/4/userConfiguration/userConfigurationsElement.xsd:43-71` vs `documents/5/userConfiguration/userConfigurationsElement.xsd:80-88` & `/tmp/wff-docs/features.html`: dynamic `<ListOption complicationSlotIds="..."/>` was introduced only in **WFF v5**; it is absent from WFF v4 (Wear OS 6 / API 36).
2. **Compass / magnetometer** (`expedition`):
   - `documents/4/common/simpleTypes/sourceType.xsd:129-140,211-215`: `sensorSourceType` exposes only 8 `ACCELEROMETER_*` sources (`ACCELEROMETER_IS_SUPPORTED`, `_X/_Y/_Z`, `_ANGLE_X/_Y/_Z/_XY`). No magnetometer, compass heading, or azimuth data source exists in WFF v4.
3. **Tap actions & interactive state machines** (`chronograph` stopwatch, `reveal` `VISIBILITY:Dynamic` tap-to-hide/reveal, `arts_culture` More Info overlay, `create` Font Manager / AI prompt):
   - `documents/4/common/simpleTypes/eventTriggerType.xsd:19-27`: `TAP` exists only on `<Images change="TAP">` (`imagesElement.xsd:34`), `<AnimatedImages change="TAP">` (`animatedImagesElement.xsd:33`), `<Photos change="TAP">` (`photosElement.xsd:38`), and `<AnimationController play="TAP">` (`animationControllerElement.xsd:33`).
   - `documents/4/common/launchElement.xsd:18-41`: `<Launch target="..."/>` only launches Android system shortcuts (`ALARM`, `BATTERY_STATUS`, `CALENDAR`, `MESSAGE`, `MUSIC_PLAYER`, `PHONE`, `SETTINGS`, `HEALTH_HEART_RATE`) or app components; WFF v4 has no mutable tap-state variable, no tap-driven `Condition`/`Transform`, and no stopwatch data source (`sourceType.xsd`).
4. **More than 5 color channels per `ColorOption`** (`shapes` 12 independent marker colors per theme):
   - `documents/4/common/simpleTypes/primitiveListTypes.xsd:109-121`: `userStyleColorOptionType` restricts `ColorOption/@colors` to `maxLength="5"`. `sceneElement.xsd:33-48` and `groupElement.xsd:44-63` do not permit `<ColorConfiguration>` in `<Scene>`/`<Group>`.
5. **Fixed non-editable Weather / Next Alarm slots** (`chronograph` slot 0, `curry` slot 0, `bedtime` slot 0):
   - `documents/4/complication/complicationSlotElement.xsd:55` **does** support `isCustomizable="FALSE"`, **however** `documents/4/complication/defaultProviderPolicyElement.xsd:26-44` (`defaultProviderType`) has no system `WEATHER` or `NEXT_ALARM` provider, and owner `EMPTY` default-provider policy requires keeping slots customizable so users can assign providers.
6. **Orbiting `ComplicationSlot`s (`corsa`), Lottie (`rotation`/`shapes`/`vista`), AOD-lite (`vista`), dynamic network/profile/AI content (`arts_culture`/`downtime`/`school`/`create`), two-progress-bar expressions (`active`/`bold_utility`), IMU momentum physics (`weave`), and dynamic text shrink-to-fit (`prime`)**:
   - Verified against `complicationSlotElement.xsd:35-41`, `partElementGroup.xsd`, `variantElements.xsd:28-32`, `/tmp/wff-docs/setup.html` (`android:hasCode="false"`), `/tmp/wff-docs/complications.html`, `gyroElements.xsd:21-38`, and `/tmp/wff-docs/features.html` (`Font/@minSize` & `TextCircular` auto-sizing are WFF v5).

## Severity Ranking (All 34 Faces)

| Rank | Face | Engine | CRIT (UF) | HIGH (UF) | MED (UF) | LOW (UF) | UF | WFF_LIM | UNSURE | Top Unambiguous Findings |
|---:|---|---|---:|---:|---:|---:|---:|---:|---:|---|
| 1 | `corsa` | Koru | 4 (4) | 3 (2) | 9 (8) | 5 (2) | 16 | 4 | 2 | slotId="0" <Complication type="SHORT_TEXT"> missing text!; slotId="1" <Complication type="SHORT_TEXT"> broken RANGED_VALUE arc ... |
| 2 | `expedition` | Koru | 3 (3) | 10 (9) | 8 (7) | 7 (3) | 22 | 3 | 3 | GOAL_PROGRESS expressions (all 6 slots: 0, 1, arc0..3); arc0..3 LONG_TEXT data source; 24h DigitalClock exp24 format |
| 3 | `colorform` | Jan | 3 (3) | 5 (5) | 4 (4) | 2 (0) | 12 | 0 | 2 | Day of week (PrideDayDateElement); All 4 digit slot bounds & artwork (jrq.b..e, PrideTimeDigitsElement); layout=horizontal + Co... |
| 4 | `weave` | Koru | 3 (2) | 9 (8) | 6 (6) | 6 (2) | 18 | 3 | 3 | GOAL_PROGRESS expressions (all 3 slots 0, 1, 2); Bulb backgrounds (SHORT_TEXT, MONOCHROMATIC_IMAGE, SMALL_IMAGE); UserConfigura... |
| 5 | `bold_utility` | Koru | 2 (2) | 6 (6) | 4 (3) | 6 (3) | 14 | 2 | 2 | All 4 Arc slots GOAL_PROGRESS transform expressions; All 4 Arc slots SHORT_TEXT & LONG_TEXT draw background arc track; All 4 Ar... |
| 6 | `rotation` | Jan | 2 (2) | 5 (5) | 6 (5) | 5 (2) | 14 | 6 | 1 | GOAL_PROGRESS expression (all 4 slots); rotationAod digital clock overlay + filled hands; ColorConfiguration (COLORWAYS) |
| 7 | `track` | Jan | 2 (2) | 5 (5) | 4 (3) | 4 (2) | 12 | 4 | 1 | Non-numeric slotIds & swapped bulb slot ID; Bulb complication position (Slot 3); ColorConfiguration (COLORWAYS) |
| 8 | `chronograph` | Koru | 2 (2) | 1 (0) | 7 (6) | 9 (5) | 13 | 4 | 2 | 15 COUNTER_CLOCKWISE TextCircular labels (tachymeter 200..85 [8..18] + hour markers 4,5,7,8 [28..31]); FullColor (Birch) AOD bl... |
| 9 | `concentric` | Koru | 1 (1) | 8 (8) | 3 (2) | 5 (2) | 13 | 2 | 2 | All 4 Arc slots GOAL_PROGRESS transform expressions; All 4 Arc slots SHORT_TEXT & LONG_TEXT draw arc track; All 4 Arc slots WEI... |
| 10 | `ink` | Jan | 1 (1) | 5 (5) | 5 (4) | 4 (1) | 11 | 4 | 2 | All 4 complication slots accent color (ikb); Tidal pool animation rotation (TidalPoolAnimationElement.e()); bg.png baked glow i... |
| 11 | `analog_arcs` | Jan | 1 (1) | 5 (4) | 7 (7) | 4 (2) | 14 | 3 | 1 | GOAL_PROGRESS in all 8 slots; Arc RANGED_VALUE / GOAL text/arc collision (ijo); Bulb SHORT_TEXT layout & colors (ikb) |
| 12 | `adventure` | Jan | 1 (1) | 5 (4) | 6 (5) | 4 (3) | 13 | 3 | 1 | All 7 theme colors (iwu.java); Default colorway (watch_face_adventure.xml); Day / "DIGITAL MODE" / Date / AM-PM (iwy(0..2), fmm... |
| 13 | `curry` | Koru | 1 (1) | 4 (4) | 6 (6) | 7 (2) | 13 | 2 | 3 | rim1 RANGED_VALUE rating (type==1); UserConfigurations (COLORWAYS); rim0..3 SHORT_TEXT / LONG_TEXT background |
| 14 | `abstract` | Jan | 1 (1) | 4 (4) | 5 (5) | 2 (0) | 10 | 0 | 2 | GOAL_PROGRESS arc transform; Minute hand pill (jar.c); SHORT_TEXT layout & disc (ikb) |
| 15 | `analog` | Jan | 1 (1) | 4 (4) | 5 (5) | 3 (1) | 11 | 0 | 2 | GOAL_PROGRESS arc transform; SHORT_TEXT missing title, wrong disc & icon (ikb); TICK_STYLES (ixq(2)) |
| 16 | `shapes` | Jan | 1 (1) | 4 (4) | 3 (3) | 5 (2) | 10 | 4 | 1 | GOAL_PROGRESS expression (Slot 0); SHORT_TEXT title/text overlap (Slot 0); ColorConfiguration (COLORWAYS) |
| 17 | `analog_bold` | Jan | 1 (1) | 4 (3) | 5 (5) | 2 (0) | 9 | 3 | 1 | <AnalogClock> origin offset!; Numerals ambient (ive(10), iwy(18,19)); Hour hand & date ambient (jar.j, ive(9)) |
| 18 | `field` | Jan | 1 (1) | 4 (3) | 6 (5) | 3 (2) | 11 | 1 | 2 | Built-in DateStampElement replaced with fake ComplicationSlot!; COLORWAYS (set_b_colorway); Hands, center rings & ticks ambient... |
| 19 | `large_scale` | Jan | 1 (1) | 4 (3) | 4 (4) | 2 (0) | 8 | 1 | 2 | Simultaneous toplinear complication slot (watch_face_accessible.xml); COLORWAYS (all_colorway + iwf); 12h leading zero & x=2 of... |
| 20 | `arts_culture` | Koru | 1 (1) | 4 (3) | 5 (3) | 5 (2) | 9 | 4 | 2 | AOD vertical clock X position (artsAmbient); Artwork visibility in AOD; AOD vertical clock size & weight |
| 21 | `pilot_bold` | Jan | 1 (1) | 3 (3) | 4 (3) | 4 (2) | 9 | 4 | 1 | 3 Complication Slots (Slots 0, 1, 2); Layout styles (COMPLICATIONS_LAYOUT_STYLES); Hour hand ambient style |
| 22 | `pilot` | Jan | 1 (1) | 2 (2) | 5 (4) | 4 (2) | 9 | 4 | 1 | 4 Complication Slots (Slots 0, 1, 2, 3); Layout styles (COMPLICATIONS_LAYOUT_STYLES); Non-cardinal numeral rotation |
| 23 | `reveal` | Koru | 0 (0) | 7 (6) | 6 (6) | 5 (2) | 14 | 2 | 2 | UserConfigurations (COLORWAYS); Missing Seconds & Date toggles; bulb0..5 RANGED_VALUE & GOAL_PROGRESS progress arc color |
| 24 | `create` | Koru | 0 (0) | 6 (4) | 4 (4) | 8 (4) | 12 | 4 | 2 | PartImage sparkle at (197, 30, 56×56) in stacked; Stacked digit scale (createGrp1); Horizontal layout AOD clock (createGrp4) |
| 25 | `time_in_time` | Jan | 0 (0) | 4 (4) | 6 (6) | 3 (1) | 11 | 2 | 1 | ColorConfiguration (COLORWAYS); Tick styles (TICK_STYLES); Ambient subdial ring opacity & color |
| 26 | `pacific` | Jan | 0 (0) | 4 (4) | 5 (5) | 4 (1) | 10 | 4 | 1 | Layout styles (COMPLICATIONS_LAYOUT_STYLES); Complication disc & track color (Slots 0 & 1); Dial markers & ticks |
| 27 | `downtime` | Koru | 0 (0) | 3 (3) | 6 (5) | 5 (2) | 10 | 1 | 3 | 12h clock leading zero; downtime slot AOD alpha inversion; Top "DOWNTIME" arc radius & center |
| 28 | `prime` | Jan | 0 (0) | 3 (3) | 3 (2) | 3 (2) | 7 | 2 | 1 | Hour Y-position on 1-word minutes; Slot 0 SHORT_TEXT icon & title; Slot 0 WEIGHTED_ELEMENTS layout |
| 29 | `vista` | Jan | 0 (0) | 3 (3) | 1 (0) | 5 (2) | 5 | 4 | 1 | Scene selector (Select Scene / COLORWAYS); Ambient scene artwork; Digital time horizontal center & 12h leading zero |
| 30 | `modular` | Koru | 0 (0) | 3 (2) | 6 (6) | 6 (3) | 11 | 2 | 2 | UserConfigurations (COLORWAYS); Semantic palette hex & opacity drift |
| 31 | `digital_bold` | Jan | 0 (0) | 3 (2) | 2 (2) | 3 (2) | 6 | 1 | 1 | Ambient digit outlines (BoldDigitalTimeElement.a, izt(0)); Interactive black cut-out border (BoldDigitalTimeElement.a) |
| 32 | `bedtime` | Koru | 0 (0) | 2 (2) | 4 (4) | 5 (2) | 8 | 1 | 2 | themeColor Vermillion color value; Clock digit font size |
| 33 | `school` | Koru | 0 (0) | 2 (2) | 5 (4) | 5 (2) | 8 | 1 | 3 | 12h clock leading zero; Top "SCHOOL" arc radius & center |
| 34 | `active` | Koru | 0 (0) | 2 (1) | 7 (6) | 6 (2) | 9 | 3 | 3 | All 5 Bulb slots text (#comp-text, #title) |

---

## Per-Face Detailed Audits (Ordered by Severity Rank)

### Rank 1: `corsa` (`rushhour` / `RushHourWatchFaceService`)

#### 1. Stock Element Inventory
- **Canvas & Scale**: `section#unified-view-scaler { width: 480; height: 480; }` (`rushhour/main.css:2`). Scale to 450px = `0.9375`.
- **Configurations** (`xml/watch_face_rushhour`, `RushHourWatchFaceService.java`):
  - `COLORWAYS`: `parent=xml/koru_default_colorway` (64 options, `jac.ag`). **Default**: `defaultOptionIndex=10` → **`C01` ("Moonstone")** (`jac.java:277`): `color-a=#D9DFF7`, `color-b=#B8C4FF`, `color-c=#565E77`, `color-d=#B1A3EF`.
  - `COMPLICATIONS_LAYOUT_STYLES`: 4 options (`Default` [2 bulbs: slots 4 & 5], `Standard` [0 slots], `Arcs` [2 bulbs + 4 arcs: slots 0–5], `Minimal` [0 slots]). **Default**: `defaultOptionIndex=0` → **`Default`** (2 bulbs).
  - 3 `BooleanUserStyleSetting`s, all **`defaultBoolean=true`**:
    - `VISIBILITY:SecondBezel` ("Seconds Bezel") — `true` shows rotating even-second bezel + pill; `false` shows static outer tick ring.
    - `VISIBILITY:Timestamp` ("Digital Time") — `true` shows digital time pill.
    - `VISIBILITY:Date` ("Date") — `true` shows day+date pill.
  - `UserStyleFlavors`: 9 flavors.
- **Outer Seconds Bezel & Minute Dial** (`rushhour/main.css:89-180`, `symbols/digital_clock.defs`):
  - `#top-triangle.inner`: `40×28` → `37.5×26.25px` at `y=24` (`22.5px`), `triangle.png` (`color-a`), AOD `triangle_aod.png`, center circles `r=8` black / `r=4` `color-d`.
  - `#indices-minutes`: 60 ticks (`minute_tick_quad.png`, `color-b` at `opacity: 0.5`), 11 minute labels `05, 10, 15, 20, 25, 30, 35, 40, 45, 50, 55` (`font-size: 28` → `26.25px`, `color-a` `#D9DFF7`). **`15` hides in interactive when SecondBezel=true and REAPPEARS in AOD (`main.css:55-56`)!**
  - `#seconds` (`SweepSecondHand`): 30 even-second digits `00..58` (`font-size: 20` → `18.75px`, `color-a`, `opacity: 0.5`) + 30 odd-second dots (`r=2.7` → `2.53px`, `color-d` at `fill-opacity: 0.4`). **AOD**: `#seconds` hides (`opacity: 0`) and **`#seconds-aod` (30 dots ONLY, no digits) fades IN** (`digital_clock.defs:1065-1167`)!
  - `#current-second`: pill at `(448, 240, 60×44)` → 450px `(391.9, 204.4, 56.25×41.25)`, border `color-b` at `0.5`, text `font-size: 28` (`26.25px`, `color-b`), fades out in AOD.
- **Inner Orbiting Elements (`#outer-rotation` + `#outer-rotation-container { angle: -60 }` — orbit with minute hand while staying upright via `#self-rotation`)**:
  - **Digital Time Pill**: `(76, 160, 132×68)` → 450px `(71.3, 150.0, 123.8×63.8)`, 3 concentric rounded rects (`color-a` 0.15, black, `color-a` 0.25), `font-size: 40` (`37.5px`, `color-a`), default `Clock.format-12h: '%d'` (no leading zero in 12h!).
  - **Hour Subdial (`#hours-ring-hand`)**: center `(155, 308)` → 450px `(145.3, 288.8)`, `130×130` → `121.9×121.9`, 12 ticks + 12 dots (`color-b`), rotating hollow pill hand (`color-d` `#B1A3EF`) + upright hour numeral (`font-size: 34` → `31.9px`, `color-b`).
  - **Date Container**: `(228, 304, 76×98)` → 450px `(213.8, 285.0, 71.3×91.9)`: weekday `%a` uppercase (`font-size: 28` → `26.25px`, `color-b`), day `BestDateTimePattern("d")` non-zero-padded (`font-size: 36` → `33.75px`, `color-d`) inside 3-layer rounded pill (`color-d` 0.1 / black / `color-d` 0.3).
  - **2 Bulb Complication Slots (`slot 4` & `slot 5`)** (`xml/watch_face_rushhour:74-103`, `main.css:203-279`, `symbols/complications.defs`):
    - Slot `4` (First Bulb, Assistant): stock `(204, 72, 108×108)` → 450px `(191.3, 67.5, 101.3×101.3)`.
    - Slot `5` (Second Bulb, Heart Rate): stock `(296, 224, 108×108)` → 450px `(277.5, 210.0, 101.3×101.3)`.
    - `bulb_supported_types`: `WEIGHTED_ELEMENTS|GOAL_PROGRESS|RANGED_VALUE|SHORT_TEXT|MONOCHROMATIC_IMAGE|SMALL_IMAGE`.
    - **Bulb internals (IDENTICAL for both slots!)**:
      - `short-text`/`monochromatic-image`/`small-image`: `#background-disc` (`fill: color-d` `#B1A3EF`, `opacity: 0.1`, hides in AOD per `main.css:73`), `#background-arc` (`start=180, sweep=360`, `fill: color-d`, `opacity: 0.3`, `arc-width: 4` → `3.75px`), text `color-a` (`#D9DFF7`, uppercase), icon `color-d` (`#B1A3EF`).
      - `ranged-value`/`goal-progress`: `start-angle: 216; sweep-angle: 288` (NOT 0..360!), ticked progress texture (`#texture-type1`/`#texture-type2` in `color-b` `#B8C4FF`) + `#progress-arc` (`arc-width: 10` → `9.38px`, `fill: color-d`, `fill-opacity: 0.2`, hides in AOD), `#indicator { r: 7; fill: color-d }`, text `color-a` (`#D9DFF7`).
- **Minute Hand**: `SweepMinuteHand` hollow pill (`M 12 -34 V-160 ...` → length `150px` from center, `color-b`), center pinion `r=12` (`color-b` 0.5) / `r=6.5` (black).

#### 2. WFF Element Inventory (`watch-faces/corsa/src/main/res/raw/watchface.xml`)
- **Metadata**: `CLOCK_TYPE=ANALOG`, `PREVIEW_TIME=10:09:36`.
- **UserConfigurations**: NONE.
- **Scene (`#FF000000`)** (26 top-level children):
  - `[0]` `PartImage bg` (solid black).
  - `[1]` `PartDraw` 138 minute ticks/dots (`#FF343848`, `AMBIENT alpha=150`).
  - `[2..11]` 10 minute `PartText`/`TextCircular` (`05, 10, 20, 25, 30, 35, 40, 45, 50, 55`; **`15` omitted!**), `facefont size=24 BOLD #FFD9DFF7`, `AMBIENT alpha=180`. **Items `[4..8]` (`20, 25, 30, 35, 40`) use `direction="COUNTER_CLOCKWISE"` with `startAngle < endAngle`!**
  - `[12]` `PartImage triangle` (`211, 22, 28×22`, `AMBIENT alpha=180`).
  - `[13]` `Group corsaGrp1` (`AMBIENT alpha=0`, rotates `[SECOND]*6`): outer dots + 30 even-second digits.
  - `[14]` `Group corsaGrp2` (`AMBIENT alpha=0`): `sec_bezel` mask + current-second pill (`#FF5E6580`, `[SECOND_Z]`, `size=26 #FFBDCAFF`).
  - `[15]` `ComplicationSlot slotId="0"` (`178, 72, 101×101`, `BoundingOval`, `defaultSystemProvider="EMPTY"`): **`SHORT_TEXT` has NO `<PartText>` at all!** Disc `#FF2B2733`, arcs `#33FFFFFF`/`#FFFFFFFF` `thickness=7`, `0..360°`, `GOAL_PROGRESS` uses `RANGED_VALUE_*`.
  - `[16]` `ComplicationSlot slotId="1"` (`275, 216, 101×101`, `BoundingOval`, `defaultSystemProvider="EMPTY"`): **`SHORT_TEXT` has a `RANGED_VALUE` `<Transform>` + overlapping title (`y=24`) & text (`y=31`)!** Disc `#FF0E1116`, arcs `#33B6D7FC`/`#FFB6D7FC` `thickness=4`, `0..360°`, `GOAL_PROGRESS` uses `RANGED_VALUE_*`.
  - `[17..18]` Digital clock pill (`80, 153, 124×64`) + `TimeText format="hh:mm"` (`size=36 BOLD #FFD9DFF7`, no ambient variant).
  - `[19..20]` Hour subdial (`124×124` at `(86, 230)`): ticks `#FFBDCAFF`/`#FF393D4E`, rotating hollow pill `#FFB1A3EF` + `[HOUR_1_12]` (`size=32 #FFBDCAFF`).
  - `[21..23]` Date (`220, 282`, `[DAY_OF_WEEK_S]` `size=29 #FFBDCAFF`; pill `218, 319, 70×56`, `[DAY_Z]` `size=34 #FFB1A3EF`).
  - `[24..25]` `AnalogClock` `MinuteHand` (`214, 57, 22×170`, `pivotY=0.98824`, no ambient variant) + center pinion (`24×24`, `#FF5C6280` / `#FF000000`).

#### 3. Diff Table (`corsa`)

| Category | Element | Stock (450px) | WFF | Classification | Severity | Notes |
|---|---|---|---|---|---|---|
| `WRONG_WIDGET_INTERNAL` | `slotId="0"` `<Complication type="SHORT_TEXT">` missing text! | Shows text/title/icon inside bulb (`complication.defs:634-669`, `rushhour/main.css:207-225`) | Contains ONLY `<Ellipse>` + `<PartImage>` — **NO `<PartText>` element at all!** | `UNAMBIGUOUS_FIX` | `CRITICAL` | Any `SHORT_TEXT` complication placed in slot 0 renders with completely invisible text! |
| `WRONG_WIDGET_INTERNAL` | `slotId="1"` `<Complication type="SHORT_TEXT">` broken `RANGED_VALUE` arc & overlapping text | `SHORT_TEXT` has no progress arc, and conditionally lays out icon/title/text (`complication.css:34-38,108-144`) | Contains `<Transform>` referencing `[COMPLICATION.RANGED_VALUE_VALUE]` inside `SHORT_TEXT`, plus unconditional overlapping `PartText` at `y=24` (`TITLE`) and `y=31` (`TEXT`) | `UNAMBIGUOUS_FIX` | `CRITICAL` | Corrupted copy-paste layout; `TITLE` and `TEXT` overlap vertically and invalid `RANGED_VALUE_*` tags appear in `SHORT_TEXT` |
| `WRONG_WIDGET_INTERNAL` | Both Bulb slots `GOAL_PROGRESS` transform expressions | Uses goal progress value/target (`complication.defs:502`) | Uses `[COMPLICATION.RANGED_VALUE_VALUE]` / `MIN` / `MAX`! | `UNAMBIGUOUS_FIX` | `CRITICAL` | **Broken at runtime**: Steps and any `GOAL_PROGRESS` provider stay stuck at 0%! |
| `WRONG_GEOMETRY` | 5 `COUNTER_CLOCKWISE` `TextCircular` minute labels (`20, 25, 30, 35, 40`) | Upright along bottom half at `120°..240°` (`rushhour/symbols/digital_clock.defs:19-45`) | `direction="COUNTER_CLOCKWISE"` with **`startAngle < endAngle`** (`108..132`, `138..162`, `168..192`, `198..222`, `228..252`) | `UNAMBIGUOUS_FIX` | `CRITICAL` | Sweeps 336° the long way and renders all 5 bottom minute labels on the **top half** of the dial! Must swap `startAngle` and `endAngle` |
| `WRONG_COLOR` | Mismatched & wrong Bulb slot colors/strokes (`slotId="0"` vs `slotId="1"`) | Both slots identical in `C01 Moonstone`: disc `color-d@0.1` (`#1AB1A3EF`), text `color-a` (`#FFD9DFF7`), icon `color-d` (`#FFB1A3EF`), `short-text` ring `color-d@0.3` `3.75px`, `ranged` arc `color-d@0.2` `9.38px` + ticks `color-b` (`#FFB8C4FF`), dot `color-d` (`rushhour/main.css:207-271`) | `slotId="0"`: `#FF2B2733` disc + `#FFFFFFFF` 7px arc; `slotId="1"`: `#FF0E1116` disc + `#FFB6D7FC` (`theme.css` fallback!) 4px arc; icons untinted | `UNAMBIGUOUS_FIX` | `HIGH` | Slot 0 and Slot 1 don't even match each other, and Slot 1 uses the fallback `#B6D7FC` instead of `C01 Moonstone` |
| `WRONG_WIDGET_INTERNAL` | Bulb `RANGED_VALUE`/`GOAL_PROGRESS` arc angle & `WEIGHTED_ELEMENTS` | `start-angle: 216; sweep-angle: 288` (`rushhour/main.css:230-231`); `WEIGHTED_ELEMENTS` uses colored segments; indicator only for rating; `<Upper>` | `startAngle=0..360` (full circle); `WEIGHTED_ELEMENTS` has no `WeightedStroke`; indicator drawn unconditionally; no `<Upper>` | `UNAMBIGUOUS_FIX` | `HIGH` | Wrong progress sweep (`360°` vs `288°`) and missing `WeightedStroke` / `Condition`s |
| `WRONG_AMBIENT` | Missing AOD outer seconds dots (`#seconds-aod`) | `#seconds-aod` fades IN 30 odd-second dots (`r=2.53px`, `color-d@0.4`) when interactive bezel hides (`rushhour/symbols/digital_clock.defs:1065-1167`) | `corsaGrp1` hides BOTH digits and dots (`AMBIENT alpha=0`), leaving empty outer rim in AOD | `UNAMBIGUOUS_FIX` | `MEDIUM` | Split dots out of `corsaGrp1` (or add AOD dots group with `alpha=0, AMBIENT alpha=255`) |
| `MISSING` | Minute `'15'` numeral in AOD | `'15'` at 3 o'clock hidden in interactive (behind `#current-second` pill), shown in AOD (`rushhour/main.css:55-56`, `digital_clock.defs:30-34`) | `'15'` completely omitted | `UNAMBIGUOUS_FIX` | `MEDIUM` | Add `'15'` `PartText` with `alpha="0"` and `<Variant mode="AMBIENT" target="alpha" value="180"/>` |
| `WRONG_AMBIENT` | Bulb `background-disc` & `progress-arc` AOD visibility | `background-disc` & `progress-arc` hide (`opacity: 0`) in AOD (`rushhour/main.css:73,274`) | No `<Variant mode="AMBIENT">` on any `PartDraw` disc or arc in slots 0/1 | `UNAMBIGUOUS_FIX` | `MEDIUM` | Add `AMBIENT alpha="0"` to bulb discs and progress arcs |
| `WRONG_DEFAULT` | Digital time 12h leading zero | Default `Clock.format-12h: '%d'` (no leading zero in layout 0; `rushhour/main.css:394` only sets `%02d` in layout 1) | `TimeText format="hh:mm"` (zero-pads 12h) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Use `<Condition>` on `[IS_24_HOUR_MODE]` (`h:mm` vs `HH:mm`) |
| `WRONG_DEFAULT` | Date format & uppercase transform | `day-text` `%a` `text-transform: uppercase`, `date-text` `BestDateTimePattern("d")` (no leading zero) (`rushhour/main.css:191-200`, `RushHourWatchFaceService.java:87`) | `[DAY_OF_WEEK_S]` without `<Upper>` and `[DAY_Z]` (zero-padded) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Wrap weekday in `<Upper>` and use `[DAY]` |
| `WRONG_GEOMETRY` | Minute hand length | Stock `outer-minute-hand` tip at `-160` in 480px → **`150px`** from center (`rushhour/main.css:387`) | `MinuteHand` `y=57, height=170, pivotY=0.98824` → tip extends **`168px`** from center (`+18px` too long!) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Hand extends past inner dial into outer ticks/numerals |
| `WRONG_GEOMETRY` | Top triangle size | Stock `40×28` → `37.5×26.25px` (`rushhour/main.css:90`) | `28×22px` (`PartImage triangle`) | `UNAMBIGUOUS_FIX` | `LOW` | ~25% smaller than stock |
| `WRONG_FONT` | Minute numeral & weekday font sizes | Minute numerals `28*0.9375=26.25px`; weekday `28*0.9375=26.25px` (`rushhour/main.css:102,194`) | Minute numerals `24`, weekday `29` | `UNAMBIGUOUS_FIX` | `LOW` | Minor ~2–3px size differences |
| `CONFIG_DIFF` | Missing `ColorConfiguration` | 64 colorways (`xml/koru_default_colorway`, default index 10 = C01 Moonstone) | None | `UNAMBIGUOUS_FIX` | `MEDIUM` | Expressible via WFF v4 `ColorConfiguration` |
| `CONFIG_DIFF` | Missing 3 `BooleanConfiguration` toggles (`SecondBezel`, `Timestamp`, `Date`) | 3 boolean toggles all defaulting to `true` (`xml/watch_face_rushhour:52-72`) | None | `UNAMBIGUOUS_FIX` | `MEDIUM` | Purely visual toggles — 100% expressible as WFF v4 `BooleanConfiguration`s! |
| `WFF_LIMITATION` | Orbiting inner dial elements (slots 4/5, clock, hour subdial, date) | All 5 inner elements orbit slowly once/hour inside `#outer-rotation` while counter-rotating upright (`rushhour/symbols/complications.defs:18-32`) | Fixed static positions (close to 10:09 snapshot) | `WFF_LIMITATION` | `HIGH` | Spec: `complicationSlotElement.xsd:35-41` has no `<Transform>` child and `groupElement.xsd:44-63` forbids `<ComplicationSlot>`, so slots cannot orbit around a pivot. |
| `CONFIG_DIFF` | Missing layouts (`Standard`, `Arcs`, `Minimal`) | 4 layouts enabling 2 bulbs vs 0 vs 2 bulbs + 4 arcs (`xml/watch_face_rushhour:12-51`) | Hardcoded to default `Default` (2 bulbs) | `WFF_LIMITATION` | `MEDIUM` | Spec: `sceneElement.xsd:45` places `ComplicationSlot` directly under `Scene` only (`listConfigurationElement.xsd:23-39`/`conditionElement.xsd:27-35` forbid it); `ListOption/@complicationSlotIds` is WFF v5 (`documents/5/userConfiguration/userConfigurationsElement.xsd:80-88`). |
| `WRONG_WIDGET_INTERNAL` | Bulb `texture-type1`/`texture-type2` ticked progress overlay | Progress arc overlays 29 tick marks (`rushhour/main.css:261-269`) | Plain continuous arc stroke | `WFF_LIMITATION` | `LOW` | Complex dual-layer tick-masked progress ring is hard to reproduce identically in WFF |
| `WRONG_DEFAULT` | Default complication providers | Assistant (`slot 4`), Heart Rate (`slot 5`) | `defaultSystemProvider="EMPTY"` | `UNSURE_KEEP` | `LOW` | Intentional per owner policy |
| `EXTRA` | Unused drawables (`bulb_ticks.png`, `hour_disc.png`, `sec_ring.png`, `hour_hand.png`, `second_hand.png`, `bf_*.png`, `compfont.ttf`) | None | Present in `res/` | `UNSURE_KEEP` | `LOW` | Unused assets |

---

---

### Rank 2: `expedition` ← `expedition` (`ExpeditionWatchFaceService`)

#### 3.1 Stock Element Inventory
- **Canvas**: `456×456` (`main.css:16`, scale `450/456 = 0.986842`). Background `#000000`.
- **Configurations** (`res/Zn.xml`, `ExpeditionWatchFaceService.java:89-112`, `res/AI.xml`):
  - `COLORWAYS` (`koru_default_colorway`, 64 options, `defaultOptionIndex = 20`):
    - Default (`[20]`, `Moss` / `rwf_id_color_B03`, `jac.java:224`): `color-a = #D3D7D3`, `color-b = #889288`, `color-c = #91AE83`, `color-d = #ADC3AD`.
  - `COMPLICATIONS_LAYOUT_STYLES` (5 options, `defaultOptionIndex = 4` = `Digital Max`):
    - `0` `Analog Hour Minute` (bulbs 4,5,6,7 + outer hours bezel)
    - `1` `Analog Tachymeter` (bulbs 4,5,6,7 + tachymeter bezel)
    - `2` `Analog Max` (bulbs 4,5,6,7 + arcs 0,1,2,3)
    - `3` `Digital Basic` (bulbs 5,6 + curved 8 + digital decorative bezel)
    - `4` `Digital Max` (**DEFAULT**: bulbs 5,6 + arcs 0,1,2,3 + curved 8)
  - `TICK_STYLES` (2 options, default `0`): `0` Seconds dial, `1` Compass dial (`CompassContainer` using `getDataBinding("compass", 0)`).
  - `UserStyleFlavors`: 9 flavors (`flavor_ooze_analog_max`, `flavor_glacier_digital_max`, etc.).
- **Default Layout (`4` = `Digital Max`, `TICK_STYLES = 0` = Seconds) Dial & Clock Elements**:
  - **Outer Indices** (`symbols/dial.defs:9-145`, `main.css:413-428`): 12 hour ticks (`4×16 rx=3` → `3.95×15.8px`, active `color-b = #889288`, AOD swaps to `color-c = #91AE83`), 108 sub-ticks (`outer_indices_sub.png`, `color-c` at active opacity `0.4` → AOD `1.0`).
  - **Cardinals** (`dial.defs:648-685,937-984`, `main.css:473-482`):
    - 12 o'clock: `cardinal_12_arrow.png` (`44×35` → `43.4×34.5` centered at `(225, 39.5)`, `color-c = #91AE83`, AOD `opacity 0.5`) + `#arrow-top-circle` (`cy=36 → 35.5`, `r=5 → 4.93px`, `color-d = #ADC3AD`).
    - 3/6/9 o'clock (`#cardinal-arrow`): outer circle `r=14` (`dia 27.6px` centered 36.5px from edge, `color-c` @ `0.5` = `#495742`) + `cardinal_arrow_369.png` (`16×16 → 15.8×15.8`, `color-a = #D3D7D3`, AOD `opacity 0.5`).
  - **Inner Seconds Bezel** (`dial.defs:695-935`, `main.css:353-382`):
    - Band: outer circle `r=168` (`dia 331.6px`, `color-b` @ `0.2`), inner cutout `r=139` (`dia 274.3px`, `#000000`).
    - Inner tick ring (`bezel_inner_seconds_ticks.png`, `color-b` @ `0.5`), 27 outer 10-sec separator rects (`4×16`, `color-b` @ `0.3`) + **3 extra AOD separators at `18°, 30°, 42°`** (`dial.defs:816-833`) shown in AOD when live seconds hide!
    - Seconds numbers `00`, `10..58` (`GoogleSansMono`, `font-size: 18 → 17.8px`, `r=152 → 150.0px` dia `300px`, `color-b = #889288`, hidden in AOD).
    - Live seconds (`dial.defs:921-933`): running second at `angle=14°` (`font-weight: bold`, `color-d = #ADC3AD`) + `"SECONDS"` at `start-angle=35°` (`color-d = #ADC3AD`), hidden in AOD.
  - **Digital Clock** (`symbols/digital_clock.defs`, `main.css:406-408,551-587`):
    - `Clock text`: `GoogleSansFlex-500_RW100` (AOD `GoogleSansFlex-400`), `color-a = #D3D7D3`, `font-size: 58` (`57.2px`), `Clock.format-12h: '%02d'`, `y: 31.4%+4` (`147.2px → 145.2px`).
    - 12h mode: `#am-pm-frame` pill (`x=50%+64 → 288.2`, `y=50%-66 → 159.9`, `w=40 → 39.5`, `h=30 → 29.6`, `rx=10 → 9.9`, `color-b` @ `0.3`; **in AOD shows inner black rect `36×26` making it a hollow outline!**; text `GoogleSansMono_narrow_period` 22px `color-b`).
    - 24h mode: `#am-pm-frame` hidden; clock centered (`hour x=50%-10`, `sep x=50%-5`, `min x=50%+10`).
    - `SweepSecondHand`: rotating dot at `r=144` (`142.1px` from center), `#bg r=10` (`dia 19.7px`, `color-d` @ `0.5`), `#fg r=5` (`dia 9.9px`, `color-d = #ADC3AD`), hidden in AOD, smooth sweep.
  - **Center Divider & Local Time/Date Row** (`dial_divider.defs`, `main.css:432-472`):
    - 3 capsule outlines (`stroke-width 4 → 3.95px`, `color-b` @ `0.3`): Left (`x_c=141 → 139.1, w=98 → 96.7, h=38 → 37.5`), Center (`x_c=228 → 225, w=60 → 59.2, h=37.5`), Right (`x_c=315 → 310.9, w=96.7, h=37.5`), `y_c=226 → 223.0`; horizontal connectors `w=8 → 7.9`; vertical divider `x=225, y=242..357.5` + bottom cap circle `r=2`.
    - Labels (`GoogleSansMono_narrow_period` bold `22 → 21.7px`, uppercase, `color-a = #D3D7D3`): Left `<TZ>-<AM/PM>`, Center `%a` (weekday), Right `%b %d`.
- **Complication Slots (Layout 4 = `Digital Max`, 7 slots)** (`res/Zn.xml`, `main.css:483-504,544-549,592-628`):
  - **Bulbs `5` (SE) & `6` (SW)**: `88×88` (`86.8×86.8px`), centered at `(62%, 65%)` = `(279, 292.5)` (`x=235.6, y=249.1`) and `(38%, 65%)` = `(171, 292.5)` (`x=127.6, y=249.1`). Supported: `bulb_supported_types`. Defaults: `5` Steps, `6` AQI.
    - Internals (`main.css:592-622`): **`#background-disc { display: none }` and `#background-arc { display: inline }` for ALL types including `SHORT_TEXT`, `MONOCHROMATIC_IMAGE`, `SMALL_IMAGE`!** Progress arc `fill: color-c (#91AE83)`, background arc `fill: color-c; brightness: 0.3 (#2B3427)`, indicator dot `fill: color-d (#ADC3AD)`, icon `fill: color-d (#ADC3AD)`, text `fill: color-a (#D3D7D3)` (`28px` / `22px` with icon+title).
  - **Arcs `0..3` (NE/SE/SW/NW)**: `width: 100%-72 = 384` (`378.95px`, `x=35.5, y=35.5`), `arc-width: 6` (`5.92px`), `q1..q4` (`15..75°` etc.). Supported: `WEIGHTED_ELEMENTS|GOAL_PROGRESS|RANGED_VALUE|SHORT_TEXT`. Defaults: `0` Weather, `1` Battery, `2` Distance, `3` Cardio Load.
    - Internals: `ComplicationArc` has `class='color-c'` (`#91AE83` progress arc), `#background-arc` (`color-c` @ 0.3 brightness `#2B3427`, **hidden for `SHORT_TEXT`/`LONG_TEXT`** per `complication.css:268-269`), `#indicator { fill: color-d (#ADC3AD); r: 4 }` (only for rating!), `textArc { font-size: 22 (21.7px); fill: color-a (#D3D7D3) }`, `.comp-image { fill: color-d }`.
  - **Curved Center Slot `8` (`complication-8`, `ComplicationArc.h1.curved`)**: `width: 52.4%` (`235.8px`, `x=107.1, y=107.1`), `angle: 325, sweep-angle: 72` (`325..37°`). Supported: `linear_supported_types`. Default: World Clock.
    - Internals (`main.css:488-504,624-627`): `#arc-fill-background { display: inline; arc-width: 28 (27.6px); brightness: 0.3; fill: color-d (#343A34); start-angle: 1; sweep-angle: 70 }` (solid thick pill arc; in AOD strokes `color-d` outline!); text & icon `fill: color-d (#ADC3AD)`, `font-size: 22` (`21.7px`).

#### 3.2 WFF Element Inventory (`watch-faces/expedition/src/main/res/raw/watchface.xml`)
- **Metadata**: `CLOCK_TYPE=DIGITAL`, `PREVIEW_TIME=10:09:36`.
- **UserConfigurations**: NONE (only Digital Max + Moss hardcoded).
- **Scene** (`#FF000000`):
  - `PartImage bg` (solid black `450×450`).
  - `PartDraw` (dial rings/ticks): 108 outer sub-ticks (`#FF222720`, th 2), 12 outer hour ticks (`#FF9BA69B`, th 4), inner bezel circles (`332px` `#FF202320` + `274px` `#FF000000`), 120 inner fine ticks (`#FF5A615A`, th 2.2), 27 outer seconds separators (`#FF404440`, th 3.5). No AOD variants on any ticks!
  - 26 `PartText` `TextCircular` seconds labels `00, 10..58` (`width=312`, `monofont` 18 BOLD `#FF8A968A`, AOD `alpha=0`) + `[SECOND_Z]` & `"SECONDS"` (`#FFC7CEC7`, AOD `alpha=0`).
  - Cardinals: `cardinal_top` (`x=207, y=22, w=36, h=30`), dot (`#FFAEC4AE` `10×10`), 3 circles (`28×28` `#FF485741`) + `cardinal_arrow_l/b/r` (`16×16`). No AOD variants.
  - Center divider `PartDraw`: 3 `RoundRectangle` (`97×38`, `60×38`, `97×38`, `y=204`, stroke `#FF2F332F` th 3.5), 2 connectors, vertical line `y=242..359` + dot.
  - `ComplicationSlot` `0` (`x=128, y=249, w=87, h=87`, SW bulb) & `1` (`x=236, y=249, w=87, h=87`, SE bulb): `BoundingOval`, default `EMPTY`.
    - `SHORT_TEXT`: **slot 0** has 6px `#33FFFFFF` ring + TITLE (`y=20`) + TEXT (`y=31`, overlaps TITLE!) + icon (`y=68`, 21×21, no tint); **slot 1** has 6px `#33FFFFFF` ring + NO TITLE + TEXT (`y=14, h=52`) + icon (`y=45`, 28×28, overlaps TEXT!).
    - `MONOCHROMATIC_IMAGE`/`SMALL_IMAGE`: solid purple-grey `#FF2B2733` disc + `48×48` icon (no tint).
    - `RANGED_VALUE`: `0..360°` `#33FFFFFF` track + `#FFFFFFFF` progress + ALWAYS-ON white/black dot (`18px`/`14px`) + text (`#FFFFFFFF`).
    - `GOAL_PROGRESS`: **USES `[COMPLICATION.RANGED_VALUE_VALUE/MIN/MAX]`!**
  - `ComplicationSlot` `arc0..arc3` (`x=36, y=36, w=379, h=379`, `BoundingArc` `th=6`, default `EMPTY`, types `RANGED_VALUE SHORT_TEXT LONG_TEXT GOAL_PROGRESS`):
    - `RANGED_VALUE`: `#33FFFFFF` track + `#FF91AE83` progress + always-on `#FF91AE83` dot + `TextCircular` at `width=397` (larger than 379 slot!) `#FFFFFFFF` size 20.
    - `SHORT_TEXT`: draws `#33FFFFFF` arc + `TextCircular` + `24×24` untinted icon.
    - `LONG_TEXT`: draws `#33FFFFFF` arc + **`[COMPLICATION.TITLE]` instead of `[COMPLICATION.TEXT]`**!
    - `GOAL_PROGRESS`: **USES `[COMPLICATION.RANGED_VALUE_VALUE/MIN/MAX]`!**
  - `ComplicationSlot` `arc8` (`x=107, y=107, w=236, h=236`, `BoundingArc` `190×190 th=36 324..36°`, types `SHORT_TEXT LONG_TEXT`): draws thin `6px` `#33FFFFFF` stroke + `TextCircular` size 22 `#FFE8EAED`.
  - Digital Clock `Condition` (`exp12` / `exp24`): `exp12` `TimeText format="hh"` & `mm` (`#FFD8DDD8`, size 58 MEDIUM, `y=144`) + `:` (`y=143`) + AM/PM pill (`x=289, y=160, w=38, h=29`, solid `#FF292C29`, text `#FF9BA69B`, no AOD outline); `exp24` **uses `format="hh"`** and colon `y=140`.
  - Local time/date row: 3 `PartText`s (`monobold` 21 BOLD `#FFD8DDD8`, `[TIMEZONE_ABB]-[AMPM_STRING_SHORT]`, `[DAY_OF_WEEK_S]`, `[MONTH_S] [DAY_Z]`).
  - Second dot `Group expSec`: `angle = [SECOND] * 6` (discrete 1s), `PartDraw` (`y=69` → `r=146px`), outer `#808FA885` `20×20`, inner `#FFC7DEC1` `10×10`, AOD `alpha=0`.
- **Fonts/Drawables**: `facefont.ttf`, `monofont.ttf`, `monobold.ttf` (Noto Sans Mono); unused `cardinal_12.png`, `cardinal_tri.png`, `hour_hand.png`, `minute_hand.png`, `second_hand.png`, `drawable-nodpi/bf_*.png`.

#### 3.3 Diff Table (`expedition` vs `expedition`)

| Category | Element | Stock (450px) | WFF | Classification | Severity | Notes |
|---|---|---|---|---|---|---|
| `WRONG_WIDGET_INTERNAL` | `GOAL_PROGRESS` expressions (all 6 slots: `0`, `1`, `arc0..3`) | Goal progress uses goal value / target (`complication.defs:502,722`) | Uses `[COMPLICATION.RANGED_VALUE_VALUE]`, `[RANGED_VALUE_MIN]`, `[RANGED_VALUE_MAX]` instead of `[GOAL_PROGRESS_VALUE]` / `[GOAL_PROGRESS_TARGET_VALUE]` | `UNAMBIGUOUS_FIX` | `CRITICAL` | Progress arcs & indicator dots are completely broken for `GOAL_PROGRESS` |
| `WRONG_WIDGET_INTERNAL` | `arc0..3` `LONG_TEXT` data source | `ComplicationArc` displays `#comp-text` (`[COMPLICATION.TEXT]`) (`complication.css:352`) | Renders `[COMPLICATION.TITLE]` only — `[COMPLICATION.TEXT]` omitted! | `UNAMBIGUOUS_FIX` | `CRITICAL` | Blank when `LONG_TEXT` has no title |
| `WRONG_GEOMETRY` | 24h DigitalClock `exp24` format | 24h mode renders `00..23` (`%H`) (`main.css:577-587`) | `<TimeText format="hh" hourFormat="SYNC_TO_DEVICE">` (`hh` is 12h format!) | `UNAMBIGUOUS_FIX` | `CRITICAL` | Should be `format="HH"` |
| `CONFIG_DIFF` | `UserConfigurations` (`COLORWAYS`) | 64 colorways (`res/AI.xml`, default `[20]` `Moss`: `#D3D7D3/#889288/#91AE83/#ADC3AD`) | `UserConfigurations`: NONE | `UNAMBIGUOUS_FIX` | `HIGH` | Expressible via `<ColorConfiguration>` |
| `WRONG_WIDGET_INTERNAL` | Bulbs `0`/`1` `MONOCHROMATIC_IMAGE` & `SMALL_IMAGE` bg | `#background-disc { display: none }`, `#background-arc { display: inline }` (`color-c` @ 0.3 brightness `#2B3427`) (`main.css:595-598,622`) | Draws solid purple-grey `#FF2B2733` filled disc instead of arc ring | `UNAMBIGUOUS_FIX` | `HIGH` | Wrong shape AND completely off-palette purple color |
| `WRONG_WIDGET_INTERNAL` | Bulbs `0`/`1` `SHORT_TEXT` layout mismatch & overlap | Conditional icon/title/text positioning (`main.css:605-615`, `complication.css:108-164`) | Slot `0` unconditionally overlaps TITLE (`y=20`) & TEXT (`y=31`); Slot `1` drops TITLE and overlaps TEXT (`y=14..66`) & icon (`y=45..73`) | `UNAMBIGUOUS_FIX` | `HIGH` | Add `<Condition>` branches matching stock icon/title combinations |
| `WRONG_COLOR` | Bulbs `0`/`1` arc, indicator, text & icon colors | Arc `color-c (#91AE83)`, track `#2B3427`, dot & icons `color-d (#ADC3AD)`, text `color-a (#D3D7D3)` (`main.css:593,617,621-622`, `complication_container.defs:4-13`) | Hardcoded `#FFFFFFFF` progress/dot/text, `#33FFFFFF` track, NO `tintColor` on icons | `UNAMBIGUOUS_FIX` | `HIGH` | — |
| `WRONG_WIDGET_INTERNAL` | `arc8` (`complication-8`) background & types | `#arc-fill-background { arc-width: 28 (27.6px); brightness: 0.3; fill: color-d (#343A34) }` (`main.css:488-504,624-627`); supports `linear_supported_types` (5 types) | Draws thin `6px` `#33FFFFFF` stroke; text `#FFE8EAED` instead of `#ADC3AD`; supports only `SHORT_TEXT LONG_TEXT` | `UNAMBIGUOUS_FIX` | `HIGH` | Missing iconic thick pill-arc background & `RANGED_VALUE`/`GOAL_PROGRESS`/`MONOCHROMATIC_IMAGE`/`WEIGHTED_ELEMENTS` |
| `WRONG_WIDGET_INTERNAL` | `arc0..3` `SHORT_TEXT`/`LONG_TEXT` extra arc + `TextCircular` overflow | `#background-arc { display: none }` for text types (`complication.css:268-269`); text sits inside arc radius | Draws `#33FFFFFF` arc on `SHORT_TEXT`/`LONG_TEXT`; `TextCircular width=397` exceeds `379×379` slot bounds | `UNAMBIGUOUS_FIX` | `HIGH` | `397 > 379` risks clipping; remove bg arc on text types |
| `WRONG_WIDGET_INTERNAL` | `arc0..3` & bulbs `0`/`1` always-on rating dot + missing icon `tintColor` | Rating dot ONLY shown for `ranged-value.comp-rating` (`complication.css:52-53,298-299`); `arc` dot `fill: color-d (#ADC3AD)` (`main.css:618`); icons `color-d` (`main.css:621`) | Rating dot always rendered on all `RANGED_VALUE`/`GOAL_PROGRESS`; `arc` dot uses `#91AE83` instead of `#ADC3AD`; icons untinted | `UNAMBIGUOUS_FIX` | `HIGH` | Gate indicator dot on `[COMPLICATION.RANGED_VALUE_TYPE] == 1` |
| `WRONG_AMBIENT` | Missing 3 extra AOD seconds separators | `#ten_secs_extra_aod_separators` at `18°, 30°, 42°` appear in AOD when `"XX SECONDS"` hides (`dial.defs:816-833`) | Not present — leaves a blank gap at 12–2 o'clock in AOD | `UNAMBIGUOUS_FIX` | `HIGH` | — |
| `WRONG_AMBIENT` | Missing AOD transitions on outer ticks, cardinals, AM/PM pill, and arc slots | Outer hour ticks swap `color-b → color-c`, sub-ticks `0.4 → 1.0`, cardinal arrows fade to `0.5`, AM/PM pill gains black inner cutout (`hollow outline`), arcs dim (`main.css:93-96,238-251`, `digital_clock.defs:75-79`) | None of these have AOD `<Variant>`s | `UNAMBIGUOUS_FIX` | `HIGH` | — |
| `WRONG_COLOR` | Dial/clock Moss palette hex drift | `Moss`: `a=#D3D7D3`, `b=#889288`, `c=#91AE83`, `d=#ADC3AD` (`jac.java:224`) | Uses `#FFD8DDD8`, `#FF8A968A`/`#FF9BA69B`, `#FFC7CEC7`, `#FFAEC4AE`, `#FFC7DEC1`, `#FF202320` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Minor screenshot-sampled hex drift |
| `WRONG_GEOMETRY` | Inner seconds text ring radius | `r: 152` (`150.0px` → diameter `300px`) (`main.css:376-378`) | `TextCircular width="312" height="312"` (`r=156px`, 6px too far out) | `UNAMBIGUOUS_FIX` | `MEDIUM` | — |
| `WRONG_GEOMETRY` | 12 o'clock `cardinal_top` size | `cardinal_12_arrow.png`: `44×35` (`43.4×34.5px`) at `y=40` (`39.5px`) (`main.css:474`) | `x=207, y=22, w=36, h=30` (`y_center=37`, 7.4px narrower & 4.5px shorter) | `UNAMBIGUOUS_FIX` | `MEDIUM` | — |
| `WRONG_GEOMETRY` | `exp24` colon y-offset & `SweepSecondHand` | `exp24` colon same `y=-5` as `exp12`; `SweepSecondHand` smooth sweep (`digital_clock.defs:47`) at `r=144` (`142.1px`) | `exp24` colon at `y=140` (vs `143` in `exp12`); second dot steps discretely (`[SECOND] * 6`) at `r=146px` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Use `[SECOND_MILLISECOND] * 6` (or `<SecondHand><Sweep/></SecondHand>`) |
| `WRONG_WIDGET_INTERNAL` | `arc0..3` missing `WEIGHTED_ELEMENTS`; bulbs `WEIGHTED_ELEMENTS` static | Stock `arc_supported_types` & `bulb_supported_types` include `WEIGHTED_ELEMENTS` (`res/Zn.xml:126,196`) | `arc0..3` omits `WEIGHTED_ELEMENTS`; bulbs draw only static `#33FFFFFF` ring (no `<WeightedStroke>`) | `UNAMBIGUOUS_FIX` | `MEDIUM` | — |
| `WRONG_WIDGET_INTERNAL` | Bulbs `0`/`1` icon gap in `RANGED_VALUE`/`GOAL_PROGRESS` | `ComplicationBulb.comp-w-icon { start-angle: 210; sweep-angle: 300 }` + bottom icon (`main.css:600`, `complication.css:162`) | Always full `0..360°` arc with no icon rendered | `UNAMBIGUOUS_FIX` | `MEDIUM` | — |
| `WRONG_FONT` | Clock/complication font family | Dial/date/AMPM use `GoogleSansMono` / `GoogleSansMono_narrow_period`; digital clock uses `GoogleSansFlex-500_RW100` (AOD `400`) (`main.css:31-32,406-407,465`) | Uses `Noto Sans Mono` (`monofont`/`monobold`) for mono text, and `facefont` (`weight=100`) with `weight="BOLD"` on complications | `UNAMBIGUOUS_FIX` | `MEDIUM` | — |
| `EXTRA` | Unused drawable assets + redundant `bg.png` | No `bg.png` | Redundant solid-black `bg.png` + unused `cardinal_12`, `cardinal_tri`, `hour/minute/second_hand`, `bf_*` | `UNAMBIGUOUS_FIX` | `LOW` | Dead APK assets |
| `WRONG_GEOMETRY` | `cardinal_top` dot position | `#arrow-top-circle { cy: 36 (35.5px); r: 5 (4.9px) }` (`main.css:475`) | `x=220, y=30, w=10, h=10` (`cy=35`, matches!) — but `cardinal_top` is `36×30` (`y=22..52`) | `UNAMBIGUOUS_FIX` | `LOW` | Re-align if `cardinal_top` resized to `43×35` |
| `WRONG_GEOMETRY` | `arc0..3` `RANGED_VALUE` arc radius vs slot bounds | `ComplicationArc` `379px` dia (`main.css:546`), `BoundingArc` matches | `BoundingArc` `379×379` while `<Arc>` is `373×373` (matches `arc-width: 6` centerline) — good; `TextCircular` is `397×397` (see above) | `UNAMBIGUOUS_FIX` | `LOW` | Keep `<TextCircular>` inside `379px` |
| `MISSING` | 4 other layouts (`Analog Hour Minute`, `Analog Tachymeter`, `Analog Max`, `Digital Basic`) | 5 layouts in `res/Zn.xml:18-52` switching different complication slot sets (bulbs 4–7 vs 5–6+8, ± arcs 0–3) | Only `Digital Max` implemented | `WFF_LIMITATION` | `HIGH` | Spec: `sceneElement.xsd:45` + `listConfigurationElement.xsd:23-39` + `complicationSlotElement.xsd:35-56` forbid conditional slot sets in WFF v4 (`ListOption/@complicationSlotIds` is WFF v5, `features.html`). |
| `MISSING` | Live Compass dial (`TICK_STYLES = 1`) | `CompassContainer` rotates via `getDataBinding("compass", 0)` (`symbols/compass.defs:13-18`) | Not present | `WFF_LIMITATION` | `MEDIUM` | Spec: `sourceType.xsd:129-140,211-215` exposes only 8 `ACCELEROMETER_*` sensor sources — no magnetometer, heading, or compass source exists in WFF v4. |
| `MISSING` | Ambient wave-scale transition animations | 3-phase `scale-x`/`scale-y` wave animations (`main.css:81-91`) | Instant AOD switch | `WFF_LIMITATION` | `LOW` | WFF v4 has no interactive↔ambient scale keyframe animations |
| `WRONG_GEOMETRY` | Inner bezel fine tick count | `bezel_inner_seconds_ticks.png` × 4 quadrants | 120 lines (`r=137.5..146.5`) | `UNSURE_KEEP` | `LOW` | Procedural approximation of stock quadrant PNG |
| `WRONG_AMBIENT` | Digital clock / date AOD alpha dimming | Stock swaps font weight (`500→400`) rather than dimming alpha | Dims clock (`190`) and date (`220`) | `UNSURE_KEEP` | `LOW` | Standard WFF AOD burn-in protection |
| `CONFIG_DIFF` | Default complication providers | `0` Weather, `1` Battery, `2` Distance, `3` Cardio Load, `5` Steps, `6` AQI, `8` World Clock (`res/Zn.xml:72-194`) | All 7 slots default to `EMPTY` | `UNSURE_KEEP` | `LOW` | **Intentional per owner rule** |

---

---

### Rank 3: `colorform` (`PrideWatchFaceService`)

#### Stock Element Inventory
- **Service / Builder:** `pride/PrideWatchFaceService.java` → `jhm.aa(this, 240, 240, jrp(0), 242)` → virtual canvas **`240 × 240`** (`scale = 450 / 240 = 1.875`), `backgroundColor = #FF000000`, `watch_face_pride.xml` (`res/a5.xml`).
- **Background (`jrc(12)`):** `background-interactive-img-id` = `drawable/background_img` (`240×240` full canvas), ambient opacity fades **`1.0 → 0.4`** (`jrc(17,18)`).
- **Digital Time Digits (`PrideTimeDigitsElement`, `jrc(13..16)`, `jrq`):**
  - Always 4 digits (`"hh:mm"` in 12h WITH leading zero; `"HH:mm"` in 24h), **4 distinct slot-specific bitmap sets** (`slot_0_digit_0..2`, `slot_1_digit_0..9`, `slot_2_digit_0..5`, `slot_3_digit_0..9`):
    - Slot 0 (H tens): `jrq.b = (3, 51, 94, 151) / 240` → **`450px: x=5.6, y=95.6, w=170.6, h=187.5`**.
    - Slot 1 (H ones): `jrq.c = (84, 3, 239, 124) / 240` → **`450px: x=157.5, y=5.6, w=290.6, h=226.9`**.
    - Slot 2 (M tens): `jrq.d = (60, 112, 156, 240) / 240` → **`450px: x=112.5, y=210.0, w=180.0, h=240.0`**.
    - Slot 3 (M ones): `jrq.e = (147, 82, 239, 200) / 240` → **`450px: x=275.6, y=153.75, w=172.5, h=221.25`**.
  - **Ambient (`PrideTimeDigitsElement.o()`):** alpha fades `255 → 102` (**40%**).
- **Curved Day & Date (`PrideDayDateElement`, `jrp(2)`):**
  - Font: `google_sans_flex_wdth_100_wght_500_ROND_100.ttf` (`wght=500, wdth=100, ROND=100`), size `16.0 * 1.875` = **`30.0px`**, curved arc inset `17.0 * 1.875 = 31.9px` from outer edge, starting at Android canvas angle `220°` (`310°` clockwise from 12 o'clock).
  - Day-of-week (`EEE` uppercase): **per-character rotating colors** `t = [#F47415, #E4CB16, #ABDF1C]` (orange, yellow, lime-green).
  - Date (`dd`, zero-padded): dark navy pill chip `#FF25253D` (`rgb(37,37,61)`, padding `5*1.875 = 9.4px`) behind digits; **per-digit colors** `u = [#AE92EC, #67CDFF]` (lavender, sky blue).
  - **Ambient (`PrideDayDateElement.o()`):** background chip alpha `g → 0` (**hidden!**), day & date text alpha `f → 153` (**60%**).
- **Complication Slots:** **NONE** (`watch_face_pride.xml` has zero slots).
- **Configurations:** **NONE** (`watch_face_pride.xml` has zero settings and zero flavors; `companionBuiltinConfigurationEnabled = false`, `MULTIPLE_INSTANCES_ALLOWED = false`).

#### WFF Element Inventory
- **Metadata:** `CLOCK_TYPE=DIGITAL`, `PREVIEW_TIME=10:09:36`.
- **UserConfigurations:** **EXTRA** `ListConfiguration id="layout" defaultValue="stacked"` (2 options: `stacked`, `horizontal`).
- **Scene (`#FF000000`):**
  - `layout=stacked`:
    - 12h mode hides hour tens when `[HOUR_1_12] < 10` (no leading zero!).
    - Uses ONLY 2 digit sets (`digit_t_*` for both hour digits, `digit_b_*` for both minute digits) at fixed `149×188` sizes: H-tens `(36,103)`, H-ones `(171,27)`, M-tens `(146,248)`, M-ones `(293,175)` — **no ambient fade**!
    - **HARDCODED literal `"T"`, `"H"`, `"U"`** `PartText`s (`#F2994A`, `#A8E063`, `#7ED3E8`, `size=27`, `angle=-32`, ambient `alpha=220`).
    - Date pill `#FF25253D` at `(120,14,56×40, angle=-28)` (stays visible in ambient!) + `[DAY_Z]` in single color `#AE92EC` (`size=24`, ambient `alpha=220`).
    - 4 extra `sparkle.png` images + `cf_drops.png` overlay (stay `alpha=255` in ambient).
  - `layout=horizontal` (**entirely fabricated, not in stock**): 4 inline digits (`94×169`) + 2-dot colon + `[MONTH_S] [DAY_Z]` + **`ComplicationSlot slotId="0"`** at `(169,311,113×113)` gated by `layout == 'horizontal'`.
- **Res Assets:** Unused `hour_hand.png`, `minute_hand.png`, `second_hand.png`, `digit_p0_0..9.png`, `digit_p1_0..9.png`, `bg.png`.

#### Diff Table (`colorform`)

| Category | Element | Stock (450px) | WFF | Classification | Severity | Notes |
|---|---|---|---|---|---|---|
| `WRONG_WIDGET_INTERNAL` | Day of week (`PrideDayDateElement`) | Dynamic locale `EEE` uppercase (e.g. `MON`, `TUE`, ...) | **Hardcodes static literal `"T"`, `"H"`, `"U"`**! | `UNAMBIGUOUS_FIX` | `CRITICAL` | Always displays "THU" regardless of day of week! Replace with `[DAY_OF_WEEK_S]` on `<TextCircular>` (or 7-way `<Condition>` on `[DAY_OF_WEEK]` to keep per-letter colors). |
| `WRONG_GEOMETRY` | All 4 digit slot bounds & artwork (`jrq.b..e`, `PrideTimeDigitsElement`) | Slot 0 `(5.6,95.6,170.6×187.5)` `slot_0_digit_*`; Slot 1 `(157.5,5.6,290.6×226.9)` `slot_1_digit_*`; Slot 2 `(112.5,210.0,180.0×240.0)` `slot_2_digit_*`; Slot 3 `(275.6,153.8,172.5×221.3)` `slot_3_digit_*` | All 4 slots forced to `149×188` at `(36,103)`, `(171,27)`, `(146,248)`, `(293,175)` using only 2 sets (`digit_t_*`, `digit_b_*`) | `UNAMBIGUOUS_FIX` | `CRITICAL` | Slot 1 is half stock width (`149` vs `291`); each slot in stock has unique colorform geometry/palette from `slot_{0..3}_digit_*.png`. |
| `EXTRA` | `layout=horizontal` + `ComplicationSlot slotId="0"` | Stock `watch_face_pride.xml` has **0 configs and 0 complication slots** | Adds fake `ListConfiguration id="layout"` (`horizontal`) and `ComplicationSlot slotId="0"` | `UNAMBIGUOUS_FIX` | `CRITICAL` | Invented mode & complication slot not present in stock Pride/Colorform face. Remove both. |
| `WRONG_AMBIENT` | Digit & background ambient fade (`PrideTimeDigitsElement`, `jrc(17)`) | Digits fade to `alpha = 102` (40%); `background_img` fades to `0.4` | Digits, `sparkle.png`, and `cf_drops.png` have **NO ambient variant** (stay `255` = 100%!) | `UNAMBIGUOUS_FIX` | `HIGH` | Major OLED burn-in & fidelity bug; add `<Variant mode="AMBIENT" target="alpha" value="102"/>`. |
| `WRONG_AMBIENT` | Date pill chip & day/date ambient (`PrideDayDateElement.o()`) | Pill chip `#25253D` alpha = `0` (**hidden**); day/date text alpha = `153` (60%) | Pill chip stays `255` (visible); text `alpha = 220` | `UNAMBIGUOUS_FIX` | `HIGH` | Hide pill chip (`value="0"`) and dim text to `153` in ambient. |
| `WRONG_GEOMETRY` | 12h leading zero (`PrideTimeDigitsElement` line 32) | `DateTimeFormatter.ofPattern("hh:mm", Locale.US)` — **always draws leading zero** (`slot_0_digit_0`) | `<Expression name="cfht">[HOUR_1_12] >= 10</Expression>` hides hour tens for 1–9 | `UNAMBIGUOUS_FIX` | `HIGH` | Remove `cfht` guard so `slot_0_digit_0` renders for hours 1–9. |
| `WRONG_COLOR` | Day-of-week & date digit colors (`PrideDayDateElement` lines 78–79) | Day: `#F47415`, `#E4CB16`, `#ABDF1C`; Date: 1st digit `#AE92EC`, 2nd digit `#67CDFF` | Day: `#F2994A`, `#A8E063`, `#7ED3E8`; Date: both digits `#AE92EC` | `UNAMBIGUOUS_FIX` | `HIGH` | Use exact stock RGBs; split date into `floor([DAY]/10)` (`#AE92EC`) and `[DAY]%10` (`#67CDFF`). |
| `MISSING` | Stock `background_img` (`jrc(12)`) | `drawable/background_img` (`240×240`) | Replaced with synthetic 4× `sparkle.png` + `cf_drops.png` | `UNAMBIGUOUS_FIX` | `HIGH` | Extract & use stock `background_img` directly (matching owner rule: use stock bitmap asset directly). |
| `WRONG_GEOMETRY` | Day/date arc & font size (`PrideDayDateElement`) | Curved arc (`TextCircular`, radius `193.1px`, `310°+`), `30.0px` (`16 * 1.875`), `wght=500, ROND=100` | Flat rotated boxes (`angle=-32/-28`), `size=27/24` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Render along curved arc at `30px` with `google_sans_flex` rounded medium. |
| `EXTRA` | Unused `hour_hand`, `minute_hand`, `second_hand`, `digit_p0_*`, `digit_p1_*` | None | 24 unused PNGs in `res/drawable/` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Dead assets bloat APK (especially 20 `149×188` digit PNGs). |
| `WRONG_GEOMETRY` | Duplicate expression names across `cq12`/`cq24` | N/A | Reuses `d0_36_103` etc. in both `Compare` branches | `UNAMBIGUOUS_FIX` | `MEDIUM` | Minor hygiene / validator risk; use unique expression names. |
| `WRONG_COLOR` | Horizontal slot colors (if kept — should be removed) | N/A | Hardcoded `#F28B82` / `#2B2733` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Goes away once fake horizontal layout + slot are removed. |
| `MISSING` | Arabic custom 3-letter weekday map (`PrideDayDateElement.h`) | Custom short strings for `ar` locale | Standard `[DAY_OF_WEEK_S]` | `UNSURE_KEEP` | `LOW` | Locale-specific edge case. |
| `MISSING` | RTL flipped day/date order (`PrideDayDateElement.j()`) | Flips date/day and colors in RTL | LTR only | `UNSURE_KEEP` | `LOW` | Minor RTL polish. |

---

---

### Rank 4: `weave` ← `tubes` (`TubesWatchFaceService`)

#### 7.1 Stock Element Inventory
- **Canvas**: `480×480` (`main.css:2`, scale `0.9375`). Background `#000000`.
- **Configurations** (`res/k9.xml`, `TubesWatchFaceService.java:46,319-328`, `jpm.java`, `jpl.java`, `tubes_colorway.xml`):
  - `COLORWAYS` (`tubes_colorway`, 28 options, `defaultOptionIndex = 1` = `Olive` / `rwf_id_color_D11`):
    - `jpm.java:31` (`Olive`): `color-a = #F9FEFF`, `color-b = #75AF28`, `color-c = #91FD01`, `color-d = #D2FC00`.
    - `TubesWatchFaceService.java:46` (`jpl` `"Olive"`): pill gradient `#75AF28 → #9CB191 → #DEF5D1`; `hourHand = color-a (#F9FEFF)`, `minuteHand = color-a (#F9FEFF)`, `hourHandAod = color-d (#D2FC00)`, `minuteHandAod = color-d (#D2FC00)`, `secondHand = color-d (#D2FC00)`, `handInner = #333C33`, `complicationGradientTop = #D8F7D7`, `complicationGradientBottom = #91FD01`.
  - `COMPLICATIONS_LAYOUT_STYLES` (3 options, `defaultOptionIndex = 2` = `Digital Vertical`):
    - `0` `Analog`: 1 slot (`complication-0` bottom center).
    - `1` `Digital Horizontal`: 1 slot (`complication-0` bottom center).
    - `2` `Digital Vertical` (**DEFAULT**): 2 slots (`complication-1` left, `complication-2` right).
  - `UserStyleFlavors`: 4 flavors (`flavor_lichen_analog_tubes`, `flavor_canyon_analog_tubes`, `flavor_eclipse_horizontal_tubes`, `flavor_canyon_vertical_tubes`).
- **Background Pills Field** (`symbols/pills.defs`, `main.view:22,37-48`):
  - 317 rotated capsule `<rect class="pill">` elements driven by `DistanceColorAndScale` + `IMUDataHandler` (dynamic tilt/momentum scaling & 3-stop gradient color interpolation across `#75AF28 → #9CB191 → #DEF5D1`, ambient animation enabled).
- **Clock Layouts**:
  - **Layout `2` `Digital Vertical` (DEFAULT)** (`main.css:165-184`, `digital_clock.defs`):
    - `#vertical-clock`: `x=174, y=80, w=132, h=320` → 450px: `x=163.1, y=75.0, w=123.75, h=300.0`.
    - `Clock.format-12h: '%02d'` (padded!), `font-size: 200` (`187.5px`), `font-family: GoogleSansFlex-550_W30-colon` (ultra-condensed width 30), `fill: color-d (#D2FC00)`, `letter-spacing: -3` (`-2.8px`).
    - `#vertical-clock-background`: `vertical_clock_scrim.png` (`w=230%, h=150%, x=-65%, y=-25%` of vertical-clock → `w=284.6, h=450, x=82.7, y=0`).
  - **Layout `1` `Digital Horizontal`** (`main.css:148-163`):
    - `#horizontal-clock`: `x=72, y=148, w=338, h=140` → 450px: `x=67.5, y=138.75, w=316.9, h=131.25`.
    - `font-size: 176` (`165.0px`), `font-family: GoogleSansFlex-600_W50-colon` (condensed width 50), `fill: color-d (#D2FC00)`, `letter-spacing: -3`.
    - `#horizontal-clock-background`: `horizontal_clock_scrim.png` (`w=150%, h=220%` → `475×289px` centered).
  - **Layout `0` `Analog`** (`main.css:119-146`, `analog_clock.defs`):
    - `HourHand`: `20×150` (`18.75×140.6px`), `py=135` (`tip=126.6px, tail=14.1px, y=98.4, pivotY=0.900`), `rx=10`, active `color-a (#F9FEFF)` → **AOD `color-d (#D2FC00)`**, with inner slot `#hour-hand-inner` (`x=6, w=8 → 7.5px, h=138 → 129.4px, rx=4`, `fill: #333C33`).
    - `SweepMinuteHand`: `20×200` (`18.75×187.5px`), `py=185` (`tip=173.4px, tail=14.1px, y=51.6, pivotY=0.925`), active `color-a (#F9FEFF)` → **AOD `color-d (#D2FC00)`**, with `#minute-hand-inner` (`w=7.5px, h=176.25px, fill: #333C33`).
    - `SweepSecondHand`: `6×220` (`5.625×206.25px`), `py=220` (**ZERO tail!**, `tip=206.25px, y=18.75, pivotY=1.0`), `fill: color-d (#D2FC00)`, smooth sweep, hidden in AOD.
    - Pinion: `#second-circle r=12` (`22.5px` dia, `color-d`), `#second-inner-circle r=4` (`7.5px` dia, `#000000`).
- **Complication Slots** (`res/k9.xml`, `main.css:29-118,143-145,160-162,179-183,194-201`):
  - **Slot `0` (Analog / Horizontal ONLY)**: `120×120` (`112.5×112.5px`) at `(180, 320)→(168.75, 300.0)` in Analog, `(180, 312)→(168.75, 292.5)` in Horizontal; scrim `tubes_scrim.png` (`204×204 → 191.25×191.25px`) shown only when non-empty. Default: Assistant.
  - **Slots `1` & `2` (Digital Vertical ONLY)**: `120×120` (`112.5×112.5px`) at `(24, 180)→(22.5, 168.75)` and `(336, 180)→(315.0, 168.75)`. Defaults: `1` Assistant, `2` Exercise Quick Launch.
  - Supported: `bulb_supported_types`.
  - **Bulb Internals (Olive)**:
    - `arc-width: 12` (`11.25px`), `fill: color-d (#D2FC00)` (`main.css:31,196`); `#background-arc`: `color-d @ 0.3` (`#4DD2FC00`); `text`: `GoogleSansFlex-700_RW100` (AOD `550`), `font-size: 36` (`33.75px`), `fill: color-a (#F9FEFF)` @ `brightness 1.2` (`#FFFFFF`); `SHORT_TEXT` text `fill: color-c (#91FD01)` (`main.css:68-69`).
    - `SHORT_TEXT`, `MONOCHROMATIC_IMAGE`, `SMALL_IMAGE`: `#background-disc` (`brightness: 0.3`) + **two auxiliary gradient overlays** (`complication_gradient_top.png` tinted `#D8F7D7` + `complication_gradient_bottom.png` tinted `#91FD01`, both `opacity: 0.7`, hidden in AOD! `main.css:80-103`, `TubesWatchFaceService.java:46`).
    - `ranged-value`/`goal-progress` indicator: black `r=4` (`3.75px`); rating (`comp-rating`): full `color-d` track + `r=7.5` black / `r=6` `color-a` dot.

#### 7.2 WFF Element Inventory (`watch-faces/weave/src/main/res/raw/watchface.xml`)
- **Metadata**: `CLOCK_TYPE=DIGITAL`, `PREVIEW_TIME=10:09:36`.
- **UserConfigurations**: `ListConfiguration id="layout" defaultValue="digital"` (3 options: `digital`, `horizontal`, `analog`). No ColorConfiguration.
- **Scene** (`#FF000000`):
  - `PartImage bg` (solid black `450×450`).
  - `PartDraw` (pills): 317 `Line`s + 634 `Ellipse` caps (static Olive gradient `#FF283A10..#FF93B07B`, AOD `alpha=90`).
  - **3 `ComplicationSlot`s ALWAYS PRESENT & DRAWN BEHIND CLOCK**: `0` (`x=23, y=169, 113×113`, left), `1` (`x=315, y=169, 113×113`, right), `2` (`x=169, y=300, 113×113`, bottom), `BoundingOval`, default `EMPTY`.
    - All 3 identical: `SHORT_TEXT` purple `#FF2B2733` disc + overlapping TITLE (`y=27`, 25) & TEXT (`y=35`, 39) `#FFFFFFFF` + untinted icon (`y=82`, `31×31`); `MONOCHROMATIC_IMAGE`/`SMALL_IMAGE` purple `#FF2B2733` disc + untinted `63×63` icon; `RANGED_VALUE` `7px` `#33FFFFFF`/`#FFFFFFFF` arcs + always-on white/black dot (`24px`/`18px`); **`GOAL_PROGRESS` uses `[COMPLICATION.RANGED_VALUE_*]`!**; `WEIGHTED_ELEMENTS` static `#33FFFFFF` ring.
  - `<ListConfiguration id="layout">` (drawn AFTER slots):
    - `digital` (default): `clock_scrim_v` (`x=82, y=0, 285×450`, AOD `alpha=0`) + 4 `PartText` digits (`facefont` width=50, `size="190" weight="BOLD" #FFD2FC00`, `x=131/202, y=48/199`, properly zero-padded in 12h & 24h, AOD `alpha=200`).
    - `horizontal`: `clock_scrim_h` (`x=0, y=65, 450×290`, AOD `alpha=0`) + `DigitalClock` `TimeText format="hh:mm"` (`x=35, y=125, w=380, h=150`, `size="148" BOLD #FFD2FC00`, no AOD variant).
    - `analog`: `AnalogClock` (`HourHand` `16×145`, `x=217, y=96, pivotY=0.88966`; `MinuteHand` `16×196`, `x=217, y=45, pivotY=0.91837`; `SecondHand` `4×220`, `x=223, y=40, pivotY=0.84091`, `#FFD2FC00`, AOD `alpha=0`, no `<Sweep>`) + pinion (`20×20` `#FFD2FC00` / `10×10` `#FF000000`).
- **Fonts/Drawables**: `facefont.ttf` (Google Sans Flex w=160 width=50), `compfont.ttf` (unused in XML!); unused `comp_bulb_glow.png`, `weave_bulb.png`, `drawable-nodpi/bf_*.png`.

#### 7.3 Diff Table (`weave` vs `tubes`)

| Category | Element | Stock (450px) | WFF | Classification | Severity | Notes |
|---|---|---|---|---|---|---|
| `WRONG_WIDGET_INTERNAL` | `GOAL_PROGRESS` expressions (all 3 slots `0`, `1`, `2`) | Goal progress uses goal value / target (`complication.defs:502`) | Uses `[COMPLICATION.RANGED_VALUE_VALUE/MIN/MAX]` instead of `[GOAL_PROGRESS_VALUE]` / `[GOAL_PROGRESS_TARGET_VALUE]` | `UNAMBIGUOUS_FIX` | `CRITICAL` | Completely broken progress bar & indicator for `GOAL_PROGRESS` |
| `WRONG_WIDGET_INTERNAL` | Bulb backgrounds (`SHORT_TEXT`, `MONOCHROMATIC_IMAGE`, `SMALL_IMAGE`) | `#background-disc` (brightness 0.3) + dual gradient PNGs `#D8F7D7` top / `#91FD01` bottom @ `0.7` opacity + `tubes_scrim.png` behind bulb (`main.css:30,80-115`, `TubesWatchFaceService.java:46`) | Flat purple-grey `#FF2B2733` ellipse; bundled `comp_bulb_glow.png` & `weave_bulb.png` are **never referenced** in XML! | `UNAMBIGUOUS_FIX` | `CRITICAL` | Wrong color (purple on a lime/olive face) & missing signature glow/scrim |
| `CONFIG_DIFF` | `UserConfigurations` (`COLORWAYS`) | 28 colorways (`tubes_colorway.xml`, default `Olive`: `#F9FEFF/#75AF28/#91FD01/#D2FC00`) | Missing `<ColorConfiguration>` (only `ListConfiguration layout` present) | `UNAMBIGUOUS_FIX` | `HIGH` | Expressible via `<ColorConfiguration>` |
| `WRONG_COLOR` | Bulb progress arcs, tracks, text & icons | Arc `color-d (#D2FC00)` `arc-width: 12 (11.25px)`, track `color-d @ 0.3 (#4DD2FC00)`, `SHORT_TEXT` text `color-c (#91FD01)`, other text `color-a (#F9FEFF)`, icons `color-d` / `color-a` (`main.css:31-79,194-201`) | Hardcoded `#FFFFFFFF` `7px` progress arcs, `#33FFFFFF` track, `#FFFFFFFF` text, NO `tintColor` on icons | `UNAMBIGUOUS_FIX` | `HIGH` | Both wrong thickness (7px vs 11.25px) and wrong colors |
| `WRONG_WIDGET_INTERNAL` | Bulb `SHORT_TEXT` TITLE/TEXT overlap & missing conditions | Conditional layout for icon/title/text (`complication.css:108-164`, `main.css:71-76`) | Unconditionally draws TITLE (`y=27..54`) overlapping TEXT (`y=35..73`) + icon (`y=82..113`) | `UNAMBIGUOUS_FIX` | `HIGH` | Add `<Condition>` branches |
| `WRONG_WIDGET_INTERNAL` | Bulb `RANGED_VALUE` always-on rating dot & icon gap | Percentage/goal-progress uses black `r=4` (`3.75px`) dot; rating (`comp-rating`) uses full track + `r=7.5` black / `r=6` `color-a` dot; `comp-w-icon` uses `210..510°` (`main.css:41-66`) | Always draws huge `24px`/`18px` white/black rating dot on `0..360°` arc; no icon in `RANGED_VALUE`/`GOAL_PROGRESS` | `UNAMBIGUOUS_FIX` | `HIGH` | — |
| `WRONG_GEOMETRY` | Analog `HourHand` & `MinuteHand` dimensions + missing inner slot | Hour: `18.75×140.6px` (`y=98.4, pivotY=0.900`); Minute: `18.75×187.5px` (`y=51.6, pivotY=0.925`); both have `#333C33` inner capsule (`w=7.5px`) (`main.css:124-135`, `jpl` Olive) | Hour: `16×145` (`y=96, pivotY=0.88966`); Minute: `16×196` (`y=45, pivotY=0.91837`); solid white `#FFFFFF` with NO `#333C33` inner slot (and stretched from `19×142`/`19×194` PNGs!) | `UNAMBIGUOUS_FIX` | `HIGH` | Wrong width/length & missing signature dark inner cutout |
| `WRONG_AMBIENT` | Analog hands missing AOD color swap | `HourHand`/`MinuteHand` swap from `color-a (#F9FEFF)` to `color-d (#D2FC00)` in AOD (`analog_clock.defs:40-65`, `TubesWatchFaceService.java:46`) | Hands stay solid white `#FFFFFF` in AOD | `UNAMBIGUOUS_FIX` | `HIGH` | Add AOD `HourHand`/`MinuteHand` tinted `#FFD2FC00` |
| `WRONG_GEOMETRY` | Analog `SecondHand` tail, length & sweep | `6×220` (`5.6×206.25px`), `py=220` (**ZERO tail!**, `y=18.75`, `pivotY=1.0`), smooth `<SweepSecondHand>` (`main.css:136-137`, `analog_clock.defs:7`) | `4×220`, `y=40, pivotY=0.84091` (**35px tail**, tip only `185px` instead of `206px`, 4px wide instead of 5.6px, no `<Sweep>`) | `UNAMBIGUOUS_FIX` | `HIGH` | Fix geometry (`w=6, h=206, y=19, pivotY=1.0`) + add `<Sweep />` |
| `WRONG_GEOMETRY` | `horizontal` clock font size | `font-size: 176` (`165.0px`) (`main.css:156`) | `size="148"` (17px too small!) | `UNAMBIGUOUS_FIX` | `HIGH` | — |
| `WRONG_FONT` | `digital` (Vertical) font width & `compfont` unused | Vertical clock uses `GoogleSansFlex-550_W30` (width 30, container `w=123.75px`); bulbs use `GoogleSansFlex-700_RW100` (`main.css:34,172,175`) | Uses width-50 `facefont` (`191px` total width) for both vertical clock and bulbs (`compfont.ttf` bundled but never referenced!) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Bulbs should use `compfont`; vertical clock needs W30 font |
| `WRONG_WIDGET_INTERNAL` | `WEIGHTED_ELEMENTS` static ring | Colored weighted segments (`main.css:33,200`) | Static `#33FFFFFF` ring (no `<WeightedStroke>`) | `UNAMBIGUOUS_FIX` | `MEDIUM` | — |
| `WRONG_GEOMETRY` | Horizontal clock `format="hh:mm"` in 24h mode | `Clock` uses `%02d` (12h) / `%02d` (24h) (`main.css:13`) | `format="hh:mm" hourFormat="SYNC_TO_DEVICE"` (ok in 12h, but should split `hh:mm`/`HH:mm` explicitly like `digital` does) | `UNAMBIGUOUS_FIX` | `MEDIUM` | — |
| `WRONG_AMBIENT` | `horizontal` clock missing AOD dim | Consistent AOD behavior | `weaveHorizontal` `TimeText` has no AOD `<Variant>` (unlike `weaveDigital` `alpha=200`) | `UNAMBIGUOUS_FIX` | `MEDIUM` | — |
| `WRONG_GEOMETRY` | Analog pinion sizes | `#second-circle r=12` (`22.5px` dia), `#second-inner-circle r=4` (`7.5px` dia) (`main.css:139-140`) | `20px` outer / `10px` inner | `UNAMBIGUOUS_FIX` | `MEDIUM` | — |
| `WRONG_COLOR` | Pill field brightness range | Olive gradient `#75AF28 → #9CB191 → #DEF5D1` (`TubesWatchFaceService.java:46`) | Pill strokes span `#FF283A10..#FF93B07B` (missing bright `#DEF5D1` end of gradient) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Static gradient is darkened compared to stock Olive highlight |
| `EXTRA` | Unused drawable assets + redundant `bg.png` | No `bg.png` | Redundant black `bg.png` + unused `comp_bulb_glow.png`, `weave_bulb.png`, 11 `bf_*.png` | `UNAMBIGUOUS_FIX` | `LOW` | Dead APK assets |
| `WRONG_GEOMETRY` | Bottom slot `2` `y` in `horizontal` layout | `complication-0` is `y=300` in Analog vs `y=292.5` in Horizontal (`main.css:144,161`) | Fixed `y=300` (same slot shared across layouts) | `UNAMBIGUOUS_FIX` | `LOW` | Minor 7.5px shift in Horizontal layout (tied to WFF slot limitation) |
| `EXTRA` | Overlapping complication slots across layouts (`0`, `1`, `2` all always active) | Vertical enables ONLY `1, 2`; Analog/Horizontal enable ONLY `0` (`res/k9.xml:19-35`) | All 3 slots always exist & are drawn behind clock: slot `2` collides with Vertical minutes (`y=300` over `y=199..395`), slots `0`/`1` collide with Horizontal clock | `WFF_LIMITATION` | `CRITICAL` | WFF v4 cannot conditionally enable/disable `ComplicationSlot`s per `ListConfiguration` — fundamental architectural conflict when shipping both 1-slot & 2-slot layouts in one face |
| `MISSING` | Dynamic IMU tilt/momentum pill wave animation | `IMUDataHandler` + `DistanceColorAndScale` (`main.view:37-48`, `pills.defs:4-6`, `TubesWatchFaceService.java:331-358`) | Static 317-pill `PartDraw` | `WFF_LIMITATION` | `HIGH` | WFF v4 has no per-element distance-field / momentum physics engine (gyro tilt exists only for simple transform offsets) |
| `MISSING` | Conditional `tubes_scrim.png` per non-empty slot | `TubesWatchFaceService.java:172-200` shows `204×204` (`191px`) scrim behind slot only when non-empty | No scrim behind slots (could be drawn inside non-empty `<Complication>` if slot expanded to `191×191`, though tap bounds would grow) | `WFF_LIMITATION` | `LOW` | Partial workaround possible inside `<Complication>` |
| `WRONG_AMBIENT` | Pills AOD `alpha=90` | `ambient-anim-enabled='enabled'` (`pills.defs:6`) | Dims pills to `alpha="90"` and hides clock scrims (`alpha=0`) | `UNSURE_KEEP` | `LOW` | Sensible WFF burn-in/OPR budget compromise |
| `WRONG_GEOMETRY` | `digital` vertical digit boxes `x=131/202` | `Clock #vertical-clock { x: 163.1, y: 75, w: 123.75, h: 300 }` (`main.css:172`) | 4 `PartText`s spanning `x=131..322, y=48..395` | `UNSURE_KEEP` | `LOW` | Adjusted for W50 font metrics; re-evaluate if W30 font added |
| `CONFIG_DIFF` | Default complication providers | `0` Assistant, `1` Assistant, `2` Exercise Quick Launch (`res/k9.xml:40-85`) | All 3 slots default to `EMPTY` | `UNSURE_KEEP` | `LOW` | **Intentional per owner rule** |

---

### Rank 5: `bold_utility` (`boldutility20` / `BoldUtility20WatchFaceService`)

#### 1. Stock Element Inventory
- **Canvas & Scale**: `section#unified-view-scaler { width: 456; height: 456; }` (`boldutility20/main.css:2`). Scale to 450px = `0.986842`.
- **Configurations** (`xml/watch_face_boldutility20`, `BoldUtility20WatchFaceService.java`):
  - `COLORWAYS`: `parent=xml/semantic_default_colorway` (65 options). **Default**: `defaultOptionIndex=14` → **`C04` ("Iris")** (`jac.java:283`): `color-a=#B8C5FF`, `color-b=#7286E4`, `color-c=#6067A7`, `color-d=#E3FBA1`.
  - `COMPLICATIONS_LAYOUT_STYLES`: 6 options (`Simple` [0], `Simple Date` [1], `Simple Arcs` [2], `Simple Date Arcs` [3], `Linear Minimal` [4], `Linear Max` [5]). **Default**: `defaultOptionIndex=3` → **`Simple Date Arcs`** (4 corner `ComplicationArc` slots 0–3).
  - `UserStyleFlavors`: 10 flavors.
- **Digital Clock (Default Layout 3: `Simple Date Arcs`)** (`boldutility20/main.css:84,178-187,257-294`, `symbols/digital_clock.defs`):
  - `Clock.format-12h: '%02d'` (**always zero-padded** in stacked layouts).
  - `#stacked-hour-minute-digits`: `x: 91.88; y: 34; width: 194; height: 384; font-size: 150; fill: color-a` (`#B8C5FF`), `GoogleSansFlex-stacked` → 450px: `(90.7, 33.6, w=191.4, h=378.9, font=148.0px)`.
  - **Clock AOD**: Shifts right `x: 91.88 → 132.88` (`131.1px`, centered!), interactive fill dims to `0.3` (`anim-opacity-hide-with-fill`), and `.aod` stroked outline (`stroke-width: 4` → `3.95px`) fades to `1.0`.
  - `#second-digits`: `x: 300; y: 181.74; width: 92; height: 92; font-size: 56; fill: color-d` (`#E3FBA1`) with `circle { r: 46; fill: color-d; opacity: 0.2 }` → 450px: `(296.1, 179.3, 90.8×90.8, font=55.3px)`. **AOD**: hides (`opacity: 0; display: none`).
- **Date Text (Layout 3)** (`boldutility20/main.css:173-176,259-262`, `BoldUtility20WatchFaceService.java:90-95`):
  - `#date-text-container`: `x: 58; y: 202; width: 216; height: 48` → 450px: `(57.2, 199.3, w=213.2, h=47.4)`.
  - `#text`: `font-family: GoogleSansFlex-800_RW100_S-0.05` (AOD `600`), `font-size: 56` (`55.3px`), `fill: color-b` (`#7286E4`), **`text-transform: uppercase`**, centered (`x: 50%; text-anchor: middle`), format `%a %e` (weekday + non-zero-padded day).
  - **Date AOD**: Shifts right `x: 58 → 129` (`127.3px`, centered!) and switches to lighter weight `600`.
- **Complication Slots (Layout 3 — 4 Corner Arcs)** (`xml/watch_face_boldutility20:79-142`, `main.css:85-92,126-133`, `symbols/complications.defs`):
  - Slots `0` (NE `q1`, Battery), `1` (SE `q2`, Steps), `2` (SW `q3`, Heart Rate), `3` (NW `q4`, Weather). All `arc_supported_types`: `WEIGHTED_ELEMENTS|GOAL_PROGRESS|RANGED_VALUE|SHORT_TEXT`.
  - Container `width: 100%-36` = `420` → 450px: `414.5px` (`x=17.8, y=17.8`), `start-angle: 15`, `sweep-angle: 60` per quadrant, `arc-width: 18` → `17.8px`.
  - **Arc internals**: `class='color-c'` (`#6067A7`, progress arc fill), `#background-arc` (`theme.css:7` `.complication-background-color { fill: #333333 }`, **HIDDEN for `short-text` and `long-text`** per `complication.css:268-269`!), `textArc` (`GoogleSansFlex-800_RW100` / AOD `450`, `font-size: 24` → `23.7px`, `fill: #FFFFFF`, uppercase), `.comp-image { fill: color-a }` (`#B8C5FF`), rating `#indicator { r: 9; fill: color-d }` (`#E3FBA1`, `8.9px`), `#indicator-background { r: 12; fill: black }` (`11.8px`) + split-effect arcs.

#### 2. WFF Element Inventory (`watch-faces/bold_utility/src/main/res/raw/watchface.xml`)
- **Metadata**: `CLOCK_TYPE=DIGITAL`, `PREVIEW_TIME=10:09:36`.
- **UserConfigurations**: NONE.
- **Scene (`#FF000000`)**:
  - `[0]` `PartImage bg` (solid black).
  - `[1..3]` Stacked hour/minute `PartText`s (`facefont size=148 BOLD #FFB8C5FF`, `AMBIENT alpha=220`): 12h mode wraps hour tens in `[HOUR_1_12] >= 10` (suppressing leading zero!).
  - `[4..5]` Seconds circle `(296, 179, 91×91, fill=#33E3FBA1)` + text (`secfont size=58 BOLD #FFE3FBA1`, `[SECOND_Z]`), both `AMBIENT alpha=0`.
  - `[6..7]` Date split into 2 `PartText`s (`datefont size=54 BOLD #FF7589EA letterSpacing=-2`, `AMBIENT alpha=220`): weekday `[DAY_OF_WEEK_S]` (`42, 196, 140×48, END`) and day `[DAY_Z]` (`187, 196, 84×48, START`).
  - `[8..11]` 4 Arc `ComplicationSlot`s (`arc0`..`arc3`) at `(18, 18, 414×414)`, `defaultSystemProvider="EMPTY"`, `supportedTypes="RANGED_VALUE SHORT_TEXT LONG_TEXT GOAL_PROGRESS"`. **REVERTED/STRIPPED layouts**: identical barebones template across all 4 slots with NO `Condition`, NO `WeightedStroke`, NO `Variant mode="AMBIENT"`.

#### 3. Diff Table (`bold_utility`)

| Category | Element | Stock (450px) | WFF | Classification | Severity | Notes |
|---|---|---|---|---|---|---|
| `WRONG_WIDGET_INTERNAL` | All 4 Arc slots `GOAL_PROGRESS` transform expressions | Uses goal progress value/target (`complication.defs:502`) | Uses `[COMPLICATION.RANGED_VALUE_VALUE]` / `RANGED_VALUE_MIN` / `RANGED_VALUE_MAX`! | `UNAMBIGUOUS_FIX` | `CRITICAL` | **Broken at runtime**: Steps and any `GOAL_PROGRESS` provider evaluate to 0% permanently! Must use `GOAL_PROGRESS_VALUE` / `GOAL_PROGRESS_TARGET_VALUE` |
| `WRONG_WIDGET_INTERNAL` | All 4 Arc slots `SHORT_TEXT` & `LONG_TEXT` draw background arc track | `ComplicationArc.short-text #background-arc { display: none }` & `.long-text { display: none }` (`complication.css:268-269`) | Draws full 60° `#33FFFFFF` 18px-thick `<Arc>` behind `SHORT_TEXT` and `LONG_TEXT`! | `UNAMBIGUOUS_FIX` | `CRITICAL` | Stripped/reverted template draws an unwanted thick arc track behind text-only complications |
| `WRONG_WIDGET_INTERNAL` | All 4 Arc slots `LONG_TEXT` template field | Renders `[COMPLICATION.TEXT]` (`complication.defs:823`) | Renders `[COMPLICATION.TITLE]` only! | `UNAMBIGUOUS_FIX` | `HIGH` | `LONG_TEXT` complications with no title render blank; main text is never shown |
| `WRONG_WIDGET_INTERNAL` | All 4 Arc slots `TextCircular` radius & angle range | Inline with arc (`complication.css:344-349`, within 414px slot, full 60° sweep with icon/text/arc split) | `TextCircular width="432" height="432"` (overflows `414×414` slot!) centered at `30..60°` ON TOP of the 18px progress arc | `UNAMBIGUOUS_FIX` | `HIGH` | Text clips outside slot bounds and collides directly with the progress arc and indicator dot |
| `WRONG_COLOR` | All 4 Arc slots progress arc, track, indicator, and icon colors | Progress: `color-c` (`#FF6067A7`), track: `#FF333333`, indicator: `color-d` (`#FFE3FBA1`, r=8.9/11.8), icon: `color-a` (`#FFB8C5FF`) (`boldutility20/main.css:88,127-128`, `theme.css:7`, `complications.defs:4-13`) | Progress & indicator: `#FF8A9AFF` (r=5/7), track: `#33FFFFFF`, icon: no `tintColor` (white) | `UNAMBIGUOUS_FIX` | `HIGH` | Completely wrong colors across every arc complication sub-element |
| `WRONG_WIDGET_INTERNAL` | All 4 Arc slots missing `Condition`s, `WeightedStroke`, `WEIGHTED_ELEMENTS`, & uppercase | Rating vs percentage, color ramp `WeightedStroke`, null-guarded icon, `WEIGHTED_ELEMENTS` supported type, `<Upper>` (`complication.css:277-333`, `watch_face_boldutility20:90`) | Indicator always shown even for percentage; no `WeightedStroke`; unguarded icon at fixed `(246,3)` even when null; missing `WEIGHTED_ELEMENTS`; no `<Upper>` | `UNAMBIGUOUS_FIX` | `HIGH` | Reverted/stripped widget layout compared to stock `ComplicationArc` (and compared to our own `active` arc template) |
| `WRONG_AMBIENT` | All 4 Arc slots missing ambient variants | `ComplicationArc` dims/swaps to lighter `GoogleSansFlex-450` in AOD (`boldutility20/main.css:90`) | Zero `<Variant mode="AMBIENT">` elements inside all 4 `ComplicationSlot`s | `UNAMBIGUOUS_FIX` | `HIGH` | Complications stay at full interactive brightness in AOD |
| `WRONG_DEFAULT` | Stacked 12h clock leading zero | `Clock.format-12h: '%02d'` (`boldutility20/main.css:84,178`) — zero-padded (`09`) | `<Expression name="bht">[HOUR_1_12] >= 10</Expression>` hides tens digit (` 9`) | `UNAMBIGUOUS_FIX` | `HIGH` | Directly contradicts stock `%02d` stacked layout |
| `WRONG_AMBIENT` | Stacked clock & date AOD recentering + outline style | Clock shifts `x: 91.88→132.88` (`131px`), fill dims to `0.3` + `4px` outline; Date shifts `x: 58→129` (`127px`) (`boldutility20/main.css:259-291`, `digital_clock.defs:4-28`) | Clock & date stay left-aligned in AOD at `alpha=220` solid fill, leaving empty right side where seconds disappeared | `UNAMBIGUOUS_FIX` | `MEDIUM` | Expressible via separate interactive/ambient `Group`s (`alpha=0/255`) + `<Outline>` or dimmed fill |
| `WRONG_DEFAULT` | Date format & uppercase transform | `DateText.format: '%a %e'` (non-zero-padded day) + `text-transform: uppercase` (`boldutility20/main.css:174-176`) | `[DAY_Z]` (zero-padded) and no `<Upper>` on `[DAY_OF_WEEK_S]` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Change `[DAY_Z]` → `[DAY]` and wrap weekday in `<Upper>` |
| `WRONG_GEOMETRY` | Date centering & horizontal alignment | Single centered box `(57.2, 199.3, w=213.2)` → center `x=163.8` (`boldutility20/main.css:261`) | Split into 2 boxes meeting at `x=184.5` (shifted +21px right vs stock center) | `UNAMBIGUOUS_FIX` | `LOW` | Combine into one centered `PartText` at `(57, 199, 213×48)` with `%s %d` |
| `WRONG_COLOR` | Date text color drift | `color-b = #FF7286E4` (`jac.java:283` C04 Iris) | `#FF7589EA` | `UNAMBIGUOUS_FIX` | `LOW` | Minor RGB drift (+3, +3, +6) |
| `WRONG_FONT` | Seconds font size | `font-size: 56` → `55.3px` (`boldutility20/main.css:286`) | `size="58"` | `UNAMBIGUOUS_FIX` | `LOW` | 3px larger than stock |
| `CONFIG_DIFF` | Missing `ColorConfiguration` | 65 colorways (`xml/semantic_default_colorway`, default index 14 = C04 Iris) | None | `UNAMBIGUOUS_FIX` | `MEDIUM` | Expressible in WFF v4 via `ColorConfiguration` |
| `CONFIG_DIFF` | Missing 4 slot-count-switching layouts (`Simple`, `Simple Date`, `Linear Minimal`, `Linear Max`) | 6 layouts enabling 0, 4, 1, or 7 slots (`xml/watch_face_boldutility20:12-78`) | **N28**: `Simple Date Arcs` + `Simple Arcs` (both 4 arcs) implemented via `ListConfiguration`; 0/1/7-slot layouts remain inexpressible | `WFF_LIMITATION` | `MEDIUM` | Spec: `sceneElement.xsd:45`, `listConfigurationElement.xsd:23-39`, `complicationSlotElement.xsd:35-56`; `ListOption/@complicationSlotIds` is WFF v5 (`documents/5/userConfiguration/userConfigurationsElement.xsd:80-88`). |
| `WRONG_WIDGET_INTERNAL` | Arc split-effect indicator & two-progress-bar support | Split black arcs around rating dot + dual-bar sub-progress (`boldutility20/main.css:126-133`) | Single black circle backdrop | `WFF_LIMITATION` | `LOW` | WFF v4 lacks two-progress-bar expressions |
| `WRONG_DEFAULT` | Default complication providers | Battery, Steps, Heart Rate, Weather | `defaultSystemProvider="EMPTY"` | `UNSURE_KEEP` | `LOW` | Intentional per owner policy |
| `EXTRA` | Duplicate `bf_*.png` in both `drawable/` and `drawable-nodpi/` + redundant `bg.png` | None | Unused bitmap digit files in two density buckets | `UNSURE_KEEP` | `LOW` | Unused resources |

---

---

### Rank 6: `rotation` (`RotationWatchFaceService`)

#### 5.1 Stock Element Inventory
- **Canvas**: `192 × 192` (`jhm.aa(this, 0, 0, new jrp(this, 3), 254)` → `scale = 2.34375`). Background `#FF000000`.
- **Dial Elements (`jsd:6,12`, `jsa:0,7`)**:
  - `image-indices-id` (`R.drawable.indices`): 12 radial hour dashes tinted with `iqx.g()` (`color-b`, e.g., `#90B6FF` on Skyrise `jry.b`), stays visible in ambient (`jsa:9`).
  - `rotationIndices` (`R.raw.lottiedata_indices`): 60-second continuous Lottie animation (`jrz:6` `(epochMilli % 60000) / 60000f`), with `"Rectangle 1"` tinted `iqx.g()` and `"Ellipse 1"` (orbiting hour-index disc) tinted `iqx.d()` (`color-c`, `#323AFF` on Skyrise). Hidden in ambient (`jri:20`).
- **Clock / Hands (`jsd:2-5,7-9,11,19`, `jse:0-2`, `jrz:2-5`, `jru`, `HandTextAnimationElement`)**:
  - **Hour (`jsd:7,19`, `jse:0,1,2`)**:
    - Interactive solid fill: `w=19.0` (`44.5px`), `len=75.0` (`175.8px`), `offset=-10.0` (tail `23.4px`), `r=9.0` (`21.1px`), colored `iqx.f()` (`#D4DDFF` on Skyrise).
    - **Ambient hollow outline (`jse:0`)**: `w=20.0` (`46.9px`), `len=76.0` (`178.1px`), `stroke=1.0` (`2.3px`), `r=10.0` (`23.4px`), fill hidden (`jsa:12` black mask / `jsc:8` opacity 0).
    - **Hour hand text (`jse:2`, `HandTextAnimationElement:115,219-221`)**: `"MMMd"` **UPPERCASED** (`"DEC 8"`, no leading zero), size `10.0f` (**`23.4px`**), `google_sans_flex_beta6.ttf` (`wght=1000/600, wdth=112`), dark/light auto-contrast (`jsc:19`). Hidden in ambient (`jsf:1`).
  - **Minute (`jsd:2,3,4,5,8`)**:
    - Interactive solid fill: `w=11.0` (`25.8px`), `len=93.0` (`218.0px`), `offset=-6.0` (tail `14.1px`), `r=5.0` (`11.7px`), colored `iqx.i()` (`#323AFF` on Skyrise).
    - **Ambient hollow outline (`jsd:4`)**: `w=12.0` (`28.1px`), `len=94.0` (`220.3px`), `stroke=1.0` (`2.3px`), `r=6.0` (`14.1px`), fill hidden (`jsa:3`).
    - **Minute hand text (`jsd:5`, `HandTextAnimationElement:115,219-221`)**: **`"EEEE"` (FULL weekday name, UPPERCASED**, e.g. `"TUESDAY"`), size `9.0f` (**`21.1px`**), auto-contrast (`jsc:13`). Hidden in ambient (`jsc:15`).
  - **Second (`jsd:9`, `jrz:2-5`, `jsd:11`)**:
    - Tail pill (`jrz:2`): `w=8.0` (`18.8px`), `len=22.0` (`51.6px`), `offset=-22.0`, **`r=4.0` (`9.4px` rounded pill)**, `iqx.l()` (`#FD7272` on Skyrise).
    - Line (`jrz:4`): `w=2.0` (`4.7px`, round cap), `len=87.0` (`203.9px`), `offset=-4.0` (tip at `225 - 83*2.34375 = 30.5px`!), `iqx.l()`.
    - Center outer circle (`jrz:3`): `r=8.0` (`diam 37.5px`), `iqx.l()`.
    - Center inner black dot (`jsd:11`): `r=4.0` (`diam 18.75px`), `#FF000000`.
    - **Ambient inner circle outline (`jrz:5`)**: `r=3.0` (`diam 14.1px`), `stroke=1.0` (`2.3px`), visible ONLY in ambient (`jsc:11`).
- **Complication Slots (`jrp:4`, `jse:5-8`)**:
  - **4 standard bulb slots** (`hru.h` → `ikb`, `google_sans_bold`): `0`=left, `1`=top, `2`=right, `3`=bottom. Enabled in `Max` layout (`jsa:6`).
- **Configurations (`jrp:5,6`, `jsd:10,15,16,20`, `jry`)**:
  - `COLORWAYS`: **41 options** — 6 custom Rotation palettes (`jry.a..f`: `Burnt Sage`, `Skyrise`, `Umber`, `Rain Forest`, `Neon Sage`, `Ember`) + all 35 `jac.b()` palettes (`jrx` sets `f()` to 30%-dimmed `color-a` for `jac.b()`).
  - `COMPLICATIONS_LAYOUT_STYLES`: **3 options** (`Max` [4 bulbs + indices], `Indices` [indices + Lottie, 0 bulbs], `Minimal` [no indices, 0 bulbs]).

#### 5.2 WFF Element Inventory (`watch-faces/rotation/src/main/res/raw/watchface.xml`)
- **Metadata**: `CLOCK_TYPE=ANALOG`, `PREVIEW_TIME=10:09:36`.
- **UserConfigurations**: **NONE** (Skyrise hardcoded).
- **Scene (`#FF000000`)**:
  - 12 radial `<Line>` ticks (`thickness=10`, `#FF2B364C`, ambient `alpha=150`).
  - 4 `<ComplicationSlot>`s (`0`: `84,173`, `1`: `173,84`, `2`: `263,173`, `3`: `173,263`; all `103×103`, `BoundingOval`, `EMPTY` default):
    - `SHORT_TEXT`: `#FF2B2733` disc, `<PartText x=0 y=10 w=103 h=50 size=34>` (`TEXT` only — no `TITLE`, no `ICON`).
    - `RANGED_VALUE`: `90×90` ring `thickness=7`, `#33FFFFFF`/`#FFFFFFFF`, indicator `ind` has **two white ellipses** (`#FFFFFFFF` on `#FFFFFFFF`).
    - `GOAL_PROGRESS`: **uses `[COMPLICATION.RANGED_VALUE_VALUE/MIN/MAX]`** instead of `GOAL_PROGRESS_*`!
  - `indexDisc` group: steps every 5s (`floor([SECOND]/5)*30`), `#FF323AFF` `72×72` circle, black number `size=48`, ambient `alpha=0`.
  - `<AnalogClock>`: `HourHand` (`45×175`, baked `#D4DDFF`, `y=73`, ambient `alpha=160`), `MinuteHand` (`26×218`, baked `#323AFF`, `y=21`, ambient `alpha=160`), `SecondHand` (`7×192`, `y=42`, `tintColor=#FFFD7272`, ambient `alpha=0`).
  - `hourHandText`: `[MONTH_S] [DAY_Z]`, `size=21`, `#FF14141E`, ambient `alpha=0`.
  - `minuteHandText`: `[DAY_OF_WEEK_S]`, `size=21`, `#FFFFFFFF`, ambient `alpha=0`.
  - `secTail`: sharp `<Rectangle x=216 y=225 w=19 h=52>` `#FFFD7272`, ambient `alpha=0`.
  - Center hub `<PartDraw x=206 y=206 w=38 h=38>`: `#FFFD7272` outer `38×38`, `#FF000000` inner `14×14`, **no ambient variant**.
  - `rotationAod` group (`alpha=0`, ambient `alpha=255`): `<DigitalClock>` `<TimeText format="hh:mm" size="117" weight="LIGHT" color="#FFFFFFFF"/>` drawn **on top of** dimmed filled analog hands!

#### 5.3 Diff Table (`rotation`)

| Category | Element | Stock (450px) | WFF | Classification | Severity | Notes |
|---|---|---|---|---|---|---|
| `WRONG_WIDGET_INTERNAL` | `GOAL_PROGRESS` expression (all 4 slots) | Uses goal progress value / target value (`ikb`) | Uses `[COMPLICATION.RANGED_VALUE_VALUE/MIN/MAX]` (`watchface.xml:86,89,165,168,244,247,323,326`) | `UNAMBIGUOUS_FIX` | `CRITICAL` | Replace with `[COMPLICATION.GOAL_PROGRESS_VALUE] / clamp([COMPLICATION.GOAL_PROGRESS_TARGET_VALUE], 1, 1000000)`. |
| `WRONG_AMBIENT` | `rotationAod` digital clock overlay + filled hands | Stock shows **hollow outlined analog hands** (`jse:0`, `jsd:4`) + `14.1px` hollow center ring (`jrz:5`) in normal ambient; digital time is ONLY WearOS AOD-lite (`hru.p`) | Overlays `117px` digital `hh:mm` directly ON TOP of dimmed filled analog hands (`alpha=160`) and solid `#FFFD7272` center hub (`alpha=255`) | `UNAMBIGUOUS_FIX` | `CRITICAL` | Remove `rotationAod` digital overlay; swap hour/minute hands to hollow outlines (`stroke 2.3px`) and center hub to `14px` hollow ring in ambient. |
| `CONFIG_DIFF` | `ColorConfiguration` (`COLORWAYS`) | **41 colorways**: 6 custom (`jry.a-f`: Burnt Sage, Skyrise, Umber, Rain Forest, Neon Sage, Ember) + 35 `jac.b()` (`jrp:6`) | `UserConfigurations: NONE` (Skyrise baked into PNGs/XML) | `UNAMBIGUOUS_FIX` | `HIGH` | Add `ColorConfiguration` with at least the 6 signature palettes + white hand PNGs tinted via `[CONFIGURATION.themeColor.*]`. |
| `CONFIG_DIFF` | Layout styles (`COMPLICATIONS_LAYOUT_STYLES`) | **3 layouts**: `Max`, `Indices`, `Minimal` (`jsd:10,15,16,20`) | Missing (`Max` + indices always shown) | `UNAMBIGUOUS_FIX` | `HIGH` | Add `ListConfiguration` toggling radial indices & `indexDisc` (`Minimal` hides indices). |
| `WRONG_WIDGET_INTERNAL` | `SHORT_TEXT` layout (all 4 slots) | `ikb` renders icon + title + text centered in `103px` circle, theme-tinted disc `alpha=30` | Missing `TITLE` and `MONOCHROMATIC_IMAGE`; text positioned at `y=10` (top-cropped/off-center); hardcoded `#FF2B2733` disc | `UNAMBIGUOUS_FIX` | `HIGH` | Use full 4-branch `<Condition>` (`ICON+TITLE`, `TITLE`, `ICON`, `TEXT`-only) + themed `alpha=30` disc. |
| `WRONG_WIDGET_INTERNAL` | `RANGED_VALUE` indicator dot (all 4 slots) | `ikb.aq:605`: `21.1px` white dot with `4.7px` `#FF000000` outer border | Both outer (`22px`) and inner (`16px`) ellipses use `<Fill color="#FFFFFFFF">` (`watchface.xml:70-73`) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Change outer indicator ellipse fill to `#FF000000` and handle `RANGED_VALUE_TYPE == 1` vs standard fill arc. |
| `WRONG_WIDGET_INTERNAL` | `LONG_TEXT` & `PHOTO_IMAGE` missing | Standard `ikb` bulb supports `LONG_TEXT` and `PHOTO_IMAGE` | Omitted from `supportedTypes` and `<Complication>` blocks | `UNAMBIGUOUS_FIX` | `LOW` | Add `LONG_TEXT` and `PHOTO_IMAGE` layouts to match other bulb slots. |
| `WRONG_FONT` | Minute hand text format (`minuteHandText`) | `HandTextAnimationElement:219-221`: **`"EEEE"` uppercase full weekday** (`"TUESDAY"`) | `[DAY_OF_WEEK_S]` (abbreviated mixed-case `"Tue"`) | `UNAMBIGUOUS_FIX` | `HIGH` | Use `[DAY_OF_WEEK_F]` with uppercase transform/template (e.g. `toUpper([DAY_OF_WEEK_F])` or `<Transform>`/`<Upper>`). |
| `WRONG_FONT` | Hour hand text format & size (`hourHandText`) | `HandTextAnimationElement:115,219-221`: `"MMMd"` uppercase no leading zero (`"DEC 8"`), size `10.0f` = **`23.4px`** | `[MONTH_S] [DAY_Z]` (mixed-case zero-padded `"Dec 08"`), `size="21"` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Change `[DAY_Z]` → `[DAY]`, uppercase month, and `size="23"`. |
| `WRONG_COLOR` | 12 radial index ticks | `jsd:6` + `jsa:7`: tinted with `iqx.g()` (`#90B6FF` on Skyrise `jry.b`) | Hardcoded dark `#FF2B364C` | `UNAMBIGUOUS_FIX` | `HIGH` | Color with `themeColor` `color-b` (`#FF90B6FF` for Skyrise) so ticks match stock contrast. |
| `WRONG_GEOMETRY` | Second hand length & width | `jrz:4`: `len=87.0` (`203.9px`), `offset=-4.0` → tip at **`y=30.5px`**, width `2.0f` (**`4.7px`**) | `y=42` (**`11.5px` too short**), `width=7` (`2.3px` too wide) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Extend second hand tip to `y=30`, width `5px`. |
| `WRONG_GEOMETRY` | Second hand tail shape | `jrz:2`: rounded rect `w=18.8px, len=51.6px, r=9.4px` (pill!) | Sharp `<Rectangle x=216 y=225 w=19 h=52>` (no corner radius) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Replace `<Rectangle>` with `<RoundRectangle cornerRadiusX="9.5" cornerRadiusY="9.5">`. |
| `WRONG_GEOMETRY` | Center inner black dot | `jsd:11`: `r=4.0f` → diameter **`18.75px`** | `width=14 height=14` (`4.75px` too small) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Change inner black dot to `x=9.5 y=9.5 width=19 height=19` (and hide hub in ambient, replaced by `14px` hollow ring). |
| `WRONG_GEOMETRY` | `indexDisc` discrete jump vs smooth orbit | `jsd:12` + `jrz:6`: continuous 60s Lottie animation | Discrete 5s step `floor([SECOND]/5)*30` | `UNAMBIGUOUS_FIX` | `LOW` | Can smoothly track `[SECOND_Z]`/`[SECOND_MILLISECOND]` or keep 5s snap; note Lottie morph animation itself is WFF-limited. |
| `WRONG_COLOR` | `RANGED_VALUE` arc color | `ikb` uses colorway `iqx.a()`/`b()` (`#90B6FF` on Skyrise), track `alpha=30` | Hardcoded `#FFFFFFFF` / `#33FFFFFF` | `UNSURE_KEEP` | `LOW` | Should bind to `themeColor` once `ColorConfiguration` is added. |
| `WFF_LIMITATION` | Lottie morphing `lottiedata_indices` | `R.raw.lottiedata_indices` smoothly expands/shrinks tick into disc | Approximated with rotating `<Group>` ellipse + number | `WFF_LIMITATION` | `MEDIUM` | WFF v4 has no Lottie player. |
| `WFF_LIMITATION` | Sliding/scaling hand text flip animation | `jrt` cubic-bezier 2283ms slide + scale animation (`HandTextAnimationElement`) | Instant `<Condition>` flip at `30°`/`210°` | `WFF_LIMITATION` | `LOW` | Instant flip is the standard WFF v4 equivalent. |
| `WFF_LIMITATION` | Dynamic slot visibility per layout | `Max`=4 slots, `Indices`/`Minimal`=0 slots | Static slots in WFF v4 | `WFF_LIMITATION` | `LOW` | Inherent WFF v4 constraint. |

---

---

### Rank 7: `track` (`Track2WatchFaceService`)

#### 8.1 Stock Element Inventory
- **Canvas**: **`228 × 228`** (`jhm.aa(this, 228, 228, new jsz(this, 0), 242)` → **`scale = 450 / 228 = 1.973684`**). Background `#FF000000`.
- **Digital Time (`jsz:0-6,9-18`, `jrp:18,19`, `jtc.a-e,k`)**:
  - **Interactive fonts**: `GoogleSansFlexTimeOnlyTabular_wght_600...` (stacked), `GoogleSansFlexTimeOnly_wght_600...` (linear).
  - **Ambient fonts**: **`wght=300`** (`GoogleSansFlexTimeOnlyTabular_wght_300...` / `GoogleSansFlexTimeOnly_wght_300...`)!
  - **Stacked layout (`jtc.k(1)` — used in `Single` layout)**:
    - Hour (`jtc.a`): `RectF(83.0, 90.0, 148.0, 139.0)` → **`[163.8, 177.6, 292.1, 274.3]`** (`128.3 × 96.7px`, center `x=228.0`), size `54.0f` (**`106.6px`**), colored `iqx.l()` (`color-c`, `#DEFFCE` on B44).
    - Minute (`jtc.b`): `RectF(80.5, 140.0, 147.5, 189.0)` → **`[158.9, 276.3, 291.1, 373.0]`** (`132.2 × 96.7px`, center `x=225.0`), size `54.0f` (**`106.6px`**), colored `iqx.d()` (`color-d`, `#7FF0FF` on B44).
  - **Linear layout (`jtc.k(2)` — used in `Bulb` and `Double` layouts)**:
    - Hour (`jtc.c`): `RectF(39.0, 91.5, 101.0, 136.5)` → `[77.0, 180.6, 199.3, 269.4]` (`122.4 × 88.8px`), size `50.0f` (**`98.7px`**), `color-c` (`#DEFFCE`).
    - Colon (`jtc.d`): `RectF(106.5, 91.5, 121.5, 136.5)` → `[210.2, 180.6, 239.8, 269.4]` (`29.6 × 88.8px`), size `50.0f` (`98.7px`), `color-d` (`#7FF0FF`).
    - Minute (`jtc.e`): `RectF(127.0, 91.5, 189.0, 136.5)` → `[250.7, 180.6, 373.0, 269.4]` (`122.4 × 88.8px`), size `50.0f` (`98.7px`), `color-d` (`#7FF0FF`).
- **Complication Slots (`jsz:7`, `jsw:16-19`, `jtk`, `jtl`)**:
  - **4 slots** (font `google_sans_flex_wght_700_wdth_100_rond_100`):
    - Slot `0`: `id_track_2_single_tracker_complication` (`jtl` `H=3`, `GOAL_PROGRESS|RANGED_VALUE`): full ring `start=13.263°`, `sweep=333.474°`, stroke `11.217 * 1.9737 = 22.14px`, indicator dot `8.413 * 1.9737 = 16.6px`, color `iqx.f()` (`color-a`, `#BDBDC5` on B44), track `alpha=51` (`0x33`).
    - Slot `1`: `id_track_2_left_tracker_complication` (`jtl` `H=1`, `GOAL_PROGRESS|RANGED_VALUE`): left arc `start=193.263°`, `sweep=153.474°`, stroke `13.231 * 1.9737 = 26.11px`, indicator `19.6px`, color `iqx.d()` (`color-d`, `#7FF0FF` on B44), track `alpha=51`.
    - Slot `2`: `id_track_2_right_tracker_complication` (`jtl` `H=2`, `GOAL_PROGRESS|RANGED_VALUE`): right arc `start=13.263°`, `sweep=153.474°`, stroke `26.11px`, indicator `19.6px`, color **`iqx.f()` (`color-a`, `#BDBDC5` on B44)**, track `alpha=51`.
    - Slot `3`: **`id_track_2_bottom_bulb_complication`** (`hru.h` → `ikb` bulb at **BOTTOM**, below linear time!).
  - **Tracker Ambient Behavior (`jtl:114, 486`)**: Tracker arc stroke **halves in ambient (`a() / 2.0f` → `11.1px` / `13.1px`)**!
- **Configurations (`jsz:8`, `jrp:20`, `jsw:9`, `jtb:5-7`)**:
  - `COLORWAYS`: **54 options** (`jac.d()` = `B01..B48` + `C01..C08`, wrapped in `jsy`).
  - `COMPLICATIONS_LAYOUT_STYLES`: **3 layouts**:
    1. `Single` (`id_track_2_layout_main_tracker`): stacked time + Slot `0` single tracker (no bulb).
    2. `Bulb` (`id_track_2_layout_tracker_2`): linear time + Slot `0` single tracker + Slot `3` **bottom** bulb.
    3. `Double` (`id_track_2_layout_double_tracker`): linear time + Slot `1` left tracker + Slot `2` right tracker + Slot `3` **bottom** bulb.

#### 8.2 WFF Element Inventory (`watch-faces/track/src/main/res/raw/watchface.xml`)
- **Metadata**: `CLOCK_TYPE=DIGITAL`, `PREVIEW_TIME=10:09:36`.
- **UserConfigurations**: Only `ListConfiguration id="layout"` (`defaultValue="stacked"`, **2 options**: `stacked`, `linear`). **No `ColorConfiguration`** (hardcodes `B44`: `#BDBDC5`, `#DEFFCE`, `#7FF0FF`).
- **Scene (`#FF000000`)**:
  - `<PartImage x=0 y=0 w=450 h=450><Image resource="bg"/>` (`bg.png` is 100% pure black `#000000`, `0/202500` non-black pixels).
  - `<ComplicationSlot slotId="0" x=179 y=66 w=91 h=91>` (bulb slot placed at **TOP**, always visible in both `stacked` & `linear`, `EMPTY` default, 8 types).
  - `<ComplicationSlot slotId="trackArc">` (`BoundingArc`, `thickness=24.0`, `13.263..346.737`, shown when `layout=="stacked"`, **no ambient variant**).
  - `<ComplicationSlot slotId="trackLeft">` (`BoundingArc`, `thickness=26.0`, `193.263..346.737`, `#FF7FF0FF`, shown when `layout=="linear"`, **no ambient variant**).
  - `<ComplicationSlot slotId="trackRight">` (`BoundingArc`, `thickness=26.0`, `13.263..166.737`, `#FFDEFFCE`, shown when `layout=="linear"`, **no ambient variant**).
  - `<ListConfiguration id="layout">`:
    - `stacked`: hour `x=173 y=178 w=128 h=97 size=106 BOLD #FFDEFFCE`, minute `x=156 y=277 w=132 h=97 size=106 BOLD #FF7FF0FF` (ambient `alpha=190`, still BOLD).
    - `linear`: hour `x=77 y=181 w=122 h=89 size=99 BOLD #FFDEFFCE`, colon `x=210 y=181 w=30 h=89 size=99 #FF7FF0FF`, minute `x=251 y=181 w=122 h=89 size=99 BOLD #FF7FF0FF` (ambient `alpha=190`).

#### 8.3 Diff Table (`track`)

| Category | Element | Stock (450px) | WFF | Classification | Severity | Notes |
|---|---|---|---|---|---|---|
| `WRONG_WIDGET_INTERNAL` | Non-numeric `slotId`s & swapped bulb slot ID | Integer IDs: `0`=single tracker, `1`=left tracker, `2`=right tracker, `3`=bottom bulb (`jsw:16-19`, resources L3401-3404) | `slotId="0"` used for bulb; **`slotId="trackArc"`, `"trackLeft"`, `"trackRight"`** (non-integer strings!) | `UNAMBIGUOUS_FIX` | `CRITICAL` | WFF v4 requires integer `slotId`s: rename `trackArc`→`0`, `trackLeft`→`1`, `trackRight`→`2`, bulb→`3`. |
| `WRONG_GEOMETRY` | Bulb complication position (Slot 3) | `id_track_2_bottom_bulb_complication` — placed at **BOTTOM** (below linear time, e.g. `y ≈ 290..381`) and **not shown in `Single`/stacked layout** | Placed at **TOP (`x=179, y=66, 91×91`)** and always rendered even in `stacked` layout | `UNAMBIGUOUS_FIX` | `CRITICAL` | Move Slot 3 to bottom-center (`y ≈ 293, w=91, h=91`) and wrap contents in condition `layout != "stacked"` (for `bulb` and `double` layouts). |
| `CONFIG_DIFF` | `ColorConfiguration` (`COLORWAYS`) | **54 colorways** (`jac.d()` = `B01..B48` + `C01..C08`, `jrp:20`) | Missing (`B44` hardcoded throughout) | `UNAMBIGUOUS_FIX` | `HIGH` | Add `ColorConfiguration` with stock `jac.d()` palettes (`color-a`, `color-c`, `color-d`). |
| `CONFIG_DIFF` | Missing 3rd layout (`Bulb`) | **3 layouts**: `Single` (stacked + single arc), `Bulb` (linear + single arc + bottom bulb), `Double` (linear + L/R arcs + bottom bulb) (`jtb:5-7`) | Only 2 layouts (`stacked`, `linear`); missing `Bulb` | `UNAMBIGUOUS_FIX` | `HIGH` | Add `bulb` option to `ListConfiguration id="layout"` showing linear time + Slot 0 single arc + Slot 3 bottom bulb. |
| `WRONG_GEOMETRY` | Stacked hour X-coordinate (`jtc.a`) | `83.0 * (450/228)` = **`x = 163.8`** (center `228.0`), minute `80.5 * 1.9737` = **`x = 158.9`** (center `225.0`, delta 3px) | Hour **`x = 173`** (center `237.0`), minute `x = 156` (center `222.0`) — **+9px off right, 15px hour/min misalignment!** | `UNAMBIGUOUS_FIX` | `HIGH` | Change stacked hour `x="173"` → `x="164"` and stacked minute `x="156"` → `x="159"`. |
| `WRONG_AMBIENT` | Digital time ambient weight | `jsz:0,2-5`: switches from `wght=600` interactive to **`wght=300`** light font in ambient | Keeps `weight="BOLD"` dimmed to `alpha=190` | `UNAMBIGUOUS_FIX` | `HIGH` | Add ambient `<TimeText>` or `<Font>` swap using `weight="LIGHT"` (or thin `wght=300` font) in ambient. |
| `WRONG_AMBIENT` | Tracker arcs ambient stroke width | `jtl:114,486`: stroke width **halves in ambient** (`22.1→11.1px` single, `26.1→13.1px` L/R) | **No `<Variant mode="AMBIENT">`** on any of the 3 tracker arcs (stays full 24/26px thick at 100% brightness!) | `UNAMBIGUOUS_FIX` | `HIGH` | Add ambient `<Variant>` swapping to half-thickness arcs (`11px` / `13px`) in ambient. |
| `WRONG_COLOR` | `trackRight` arc color | `jtl:177,417`: `H=1` (left) uses `iqx.d()` (`#7FF0FF`), **`H=2` (right) & `H=3` (single) use `iqx.f()` (`color-a` = `#BDBDC5` on B44)** | `trackRight` uses `#FFDEFFCE` (`color-c`) instead of `#FFBDBDC5` (`color-a`) (`watchface.xml:299,316`) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Change `trackRight` progress stroke to `color-a` (`#FFBDBDC5` / `[CONFIGURATION.themeColor.0]`). |
| `WRONG_COLOR` | Bulb slot `RANGED_VALUE`/`GOAL_PROGRESS` color | `jsy:1025-1035`: bulb `b()=o()` (`color-c`, `#DEFFCE`), text `c()=p()` (`color-d`, `#7FF0FF`) | Bulb uses `#FFBDBDC5` (`color-a`) for arc & `#FFD0D0D8` (invented off-white) for text/icons | `UNAMBIGUOUS_FIX` | `MEDIUM` | Bind bulb arc/track to `color-c` (`#DEFFCE`) and text/icons to `color-d` (`#7FF0FF`). |
| `WRONG_GEOMETRY` | Single tracker stroke & indicator dot | `jtl.ab():218`: `11.217 * 1.9737 = 22.14px` stroke, `8.413 * 1.9737 = 16.6px` dot | `thickness=24.0` (+1.9px), dot `15.6px` (-1.0px) | `UNAMBIGUOUS_FIX` | `LOW` | Adjust `trackArc` (slot 0) `thickness` → `22.1` and indicator dot → `16.6`. |
| `EXTRA` | Pure-black `bg.png` `<PartImage>` | `iirVar.q = -16777216` (`Scene backgroundColor="#FF000000"`) only | Extra `<PartImage><Image resource="bg"/></PartImage>` rendering 450×450 solid black (`0/202500` non-black pixels) | `UNAMBIGUOUS_FIX` | `LOW` | Remove redundant `bg.png` `<PartImage>` to save APK size & memory. |
| `WRONG_WIDGET_INTERNAL` | Tracker arc `RANGED_VALUE` missing icon & text | `jtl` draws tracker arc + indicator dot (and optional small icon at gap) | Arc + black indicator dot only (no icon at bottom/top gap) | `UNSURE_KEEP` | `LOW` | Check `jtl` gap icon rendering; black dot at arc tip matches `jtl.D` (`-16777216`). |
| `WRONG_WIDGET_INTERNAL` | Bulb `RANGED_VALUE` missing `TYPE == 1` indicator dot | `ikb.aq` draws white/black indicator dot for `RANGED_VALUE_TYPE == 1` | Only draws progress fill arc, no `RANGED_VALUE_TYPE == 1` branch | `UNAMBIGUOUS_FIX` | `MEDIUM` | Add `RANGED_VALUE_TYPE == 1` indicator dot branch like `pacific`/`time_in_time`. |
| `WFF_LIMITATION` | Dynamic slot switching across `Single` / `Bulb` / `Double` | `Single` enables slot 0; `Bulb` enables 0+3; `Double` enables 1+2+3 | All 4 slots coexist in XML with `<Condition>` gating visuals | `WFF_LIMITATION` | `MEDIUM` | WFF v4 cannot disable overlapping `BoundingArc` touch targets conditionally. |
| `WFF_LIMITATION` | Smooth animated ambient fade (`jtd`, `jtc.a-d`) | `ValueAnimator` cross-fades interactive/ambient weight & stroke thickness | Instant ambient swap | `WFF_LIMITATION` | `LOW` | Inherent WFF v4 behavior. |

---

---

### Rank 8: `chronograph` (`chronograph` / `ChronographWatchFaceService`)

#### 1. Stock Element Inventory
- **Canvas & Scale**: `#unified-view-scaler { width: 480; height: 480; }` (`chronograph/main.css:5`). Scale to 450px = `0.9375`.
- **Configurations** (`xml/watch_face_chronograph`, `xml/chronograph_colorway`, `ChronographWatchFaceService.java`, `classes2.dex` `jje`):
  - `COLORWAYS`: `parent=xml/chronograph_colorway` (68 options across `Default`, `ColoredDials`, `FullColor` mappings). **Default**: `defaultOptionIndex=15` → **`A16` ("Birch", `FullColor`)**:
    - `color-a=#A4B4AE` (bezel bg in interactive; hands & subdial AOD dots in AOD)
    - `color-b=#D9E4D8` (dial bg in interactive; ticks, markers, bezel text, static comp, subdial bg in AOD)
    - `color-c=#394132` (dial ticks, bezel text, hour markers, minute hand, static comp in interactive; subdial ticks in AOD)
    - `color-d=#D4FF13` (bezel dots, subdial hands)
    - `color-e=#2B342C` (subdial backgrounds in interactive)
    - `color-f=#889988` (hour hand, subdial ticks in interactive)
  - `COMPLICATIONS_LAYOUT_STYLES`: 4 options (`Default` [slot 0 linear weather], `Bulb` [slot 1], `Arcs` [slot 0 + 4 arcs 2–5], `Arcs and Bulb` [slot 1 + 4 arcs 2–5]). **Default**: `defaultOptionIndex=0` → **`Default`** (static date/time + linear weather slot 0).
  - `Z_BEZEL_STYLE`: 4 options (`Tachymeter` [0, default], `Pulsometer` [3], `Telemeter (km)` [1], `Telemeter (mi)` [2]).
  - `UserStyleFlavors`: 5 flavors (`Birch`, `Titanium`, `Aquamarine`, `Eclipse`, `Sail`).
- **Dial & Bezel (Default: Birch `FullColor` + Tachymeter)** (`main.css:53-135,300-309,657-821`, `symbols/dials.defs`, `symbols/bezels.defs`, `symbols/time_overlay.defs`):
  - Outer bezel ring: `480` → `450px` (`color-a` `#A4B4AE` interactive → **`#000000` black in AOD** per `main.css:774`!).
  - Inner dial disc: `400` → `375px` (`color-b` `#D9E4D8` interactive → **`#000000` black in AOD** via `.dials-background.aod` per `main.css:662-669`!).
  - Tachymeter bezel (`bezels.defs`): `'TACHYMETER'` at 22.5° + 20 dots (`r=4→3.75px`, `color-d` `#D4FF13`, AOD `color-b`) & 20 scale numbers (`500..60`, `font-size: 22` → `20.6px`, `color-c` `#394132`, AOD `color-b` `#D9E4D8`). Bottom numbers `200..85` use `.marker-above` (upright along bottom arc).
  - Dial ticks (`400×400` → `375×375`): 12 major ticks (`4×20` → `3.75×18.75`), 108 minor ticks (`4×12` → `3.75×11.25`, `fill-opacity: 0.5`), `color-c` interactive → `color-b` AOD.
  - Hour numerals (`time_overlay.defs`): 9 numbers (`12, 1, 2, 4, 5, 7, 8, 10, 11` — skipping 3/6/9 for subdials), `font-size: 28` → `26.25px`, `color-c` interactive → `color-b` AOD; bottom numbers `4, 5, 7, 8` use `.marker-below` (upright).
  - 3 Subdials (`120×120` → `112.5×112.5` at center offsets `(-108, 0)`, `(+108, 0)`, `(0, +108)` → `(-101.25, 0)`, `(+101.25, 0)`, `(0, +101.25)`):
    - Left (`12, 3, 6, 9` chrono hours), Right (`30, 10, 20` chrono minutes), Bottom (`60, 15, 30, 45` live seconds).
    - Interactive: bg `color-e` (`#2B342C`), ticks `color-f` (`#889988`), hand `hand_subdial.png` (`12×66` → `11.25×61.9`, `color-d` `#D4FF13`).
    - **AOD**: hands hide (`opacity: 0`) AND **3 center dots (`r=6` → `5.6px`, `color-a` `#A4B4AE`) appear** (`dials.defs:555-693`, `main.css:86,804`), subdial bg swaps to `color-b` (`#D9E4D8`), ticks to `color-c` (`#394132`).
- **Static Date, Digital Time & Linear Weather Slot 0** (`main.css:169,350-369,672-674`, `main.view:28-55`, `ChronographWatchFaceService.java:627`):
  - Positioned in `.center-complication-container { x: 50%; y: 50%-88; }` (`y=142.5px` in 450px).
  - `#date`: `BestDateTimePattern("MMMd")` (non-zero-padded day), `text-transform: uppercase`, `font-size: 28` → `26.25px`, `color-c` `#394132` at `opacity: 0.8` (AOD swaps to `color-b` `#D9E4D8`).
  - `.digital-time`: 12h `"%I:%M %p"` (zero-padded 12h + uppercase AM/PM), 24h `"%R"` (zero-padded 24h `HH:mm`), `font-size: 28` → `26.25px`, `color-c` at `0.8` (AOD `color-b`).
  - Slot `0` (`#complication-0`, `ComplicationLinear`): `fixedComplicationDataSource=true`, Weather default, `linear_supported_types` (`SHORT_TEXT|WEIGHTED_ELEMENTS|GOAL_PROGRESS|RANGED_VALUE|MONOCHROMATIC_IMAGE`), `width: 118` (`110.6px`), `y: 50%+19`, uppercase, `color-c` at `0.8` (AOD `color-b`).
- **Analog Clock Hands** (`main.css:106-126,780-796`, `symbols/analog_clock.defs`):
  - `HourHand`: `20×140` (`18.75×131.25px`) with hollow lume slot, `color-f` (`#889988`) interactive → `color-a` (`#A4B4AE`) AOD.
  - `MinuteHand`: `16×180` (`15×168.75px`) with hollow lume slot, `color-c` (`#394132`) interactive → `color-a` (`#A4B4AE`) AOD.
  - Center pinion `.analog-hands-hole`: `r=4` (`3.75px`), `color-black` (wait: in `FullColor` let's note WFF uses `#FFD9E4D8` dial color).
  - Live `SweepSecondHand` in bottom subdial (stops/hides in AOD).

#### 2. WFF Element Inventory (`watch-faces/chronograph/src/main/res/raw/watchface.xml`)
- **Metadata**: `CLOCK_TYPE=ANALOG`, `PREVIEW_TIME=10:09:36`.
- **UserConfigurations**: NONE.
- **Scene (`#FF000000`)** (54 top-level children):
  - `[0]` `PartImage bg` (solid black).
  - `[1]` `PartDraw` bezel (`#FFA4B4AE`, 450×450) + dial (`#FFD9E4D8`, 375×375) with **`AMBIENT alpha=120`**.
  - `[2]` `PartDraw` 20 tachymeter dots (`7.5×7.5`, `#FFD4FF13`, `AMBIENT alpha=150`).
  - `[3..23]` 21 tachymeter `PartText`/`TextCircular` (`facefont size=17/18 BOLD #FF343B2D`, `AMBIENT alpha=150`). **Items `[8..18]` (`200..85`) use `direction="COUNTER_CLOCKWISE"` with `startAngle < endAngle` (e.g. `96..120`, `168..192`)!**
  - `[24]` `PartDraw` 120 dial ticks (`#FF343B2D` / `#80343B2D`, `AMBIENT alpha=150`).
  - `[25..33]` 9 hour numeral `PartText`/`TextCircular` (`facefont size=25 BOLD #FF343B2D`, `AMBIENT alpha=180`). **Items `[28..31]` (`4, 5, 7, 8`) use `direction="COUNTER_CLOCKWISE"` with `startAngle < endAngle` (e.g. `108..132`, `228..252`)!**
  - `[34..45]` 3 subdials (`112.5×112.5`, `#FF2B342C` fill, `#FF9BA79B` ticks & numerals `size=21`, `AMBIENT alpha=150/160`).
  - `[46]` Date `PartText` `(140, 96, 170×25, size=23 BOLD #CC343B2D, [MONTH_S] [DAY_Z], AMBIENT alpha=190)`.
  - `[47]` Digital time `Condition` (`125, 122, 200×26, size=24 BOLD #CC343B2D, AMBIENT alpha=190`): 12h `%d:%s %s` (`[HOUR_1_12]`), 24h `%d:%s` (`[HOUR_0_23]`).
  - `[48..50]` 3 subdial hands (`PartImage subdial_hand`, `11×62`, `AMBIENT alpha=0`; `[50]` rotates `[SECOND]*6`).
  - `[51]` `ComplicationSlot slotId="wx"` `(170, 160, 111×26)`, `BoundingBox`, `defaultSystemProvider="EMPTY"`, `supportedTypes="SHORT_TEXT LONG_TEXT MONOCHROMATIC_IMAGE SMALL_IMAGE PHOTO_IMAGE RANGED_VALUE GOAL_PROGRESS"`, `compfont size=24 BOLD #FF343C2D`, icon tint `#FF485246`, `AMBIENT alpha=220/170`.
  - `[52]` `AnalogClock`: `hour_hand` (`27×139`), `minute_hand` (`23×177`), `AMBIENT alpha=160`.
  - `[53]` Center dot `8×8` `#FFD9E4D8` (no ambient variant).

#### 3. Diff Table (`chronograph`)

| Category | Element | Stock (450px) | WFF | Classification | Severity | Notes |
|---|---|---|---|---|---|---|
| `WRONG_GEOMETRY` | 15 `COUNTER_CLOCKWISE` `TextCircular` labels (tachymeter `200..85` `[8..18]` + hour markers `4,5,7,8` `[28..31]`) | Bottom-half labels upright at `108°..255°` (`bezels.defs`, `time_overlay.defs:25-36`) | `direction="COUNTER_CLOCKWISE"` with **`startAngle < endAngle`** (e.g. `96..120`, `168..192`, `108..132`) | `UNAMBIGUOUS_FIX` | `CRITICAL` | In WFF `TextCircular`, `COUNTER_CLOCKWISE` with `startAngle < endAngle` sweeps 336° the long way around and centers the text **180° on the OPPOSITE side of the watch**! Must swap `startAngle` and `endAngle` (so `startAngle > endAngle`) on all 15 elements |
| `WRONG_AMBIENT` | `FullColor` (`Birch`) AOD black-background & light-foreground color swap | Bezel & dial turn `#000000` black in AOD; ticks, bezel text, hour markers, static date/time/weather swap to `color-b` (`#D9E4D8`); hands swap to `color-a` (`#A4B4AE`) (`chronograph/main.css:660-821`) | Bright `#A4B4AE`/`#D9E4D8` full-screen discs remain ON at `alpha=120` in AOD with dark `#343B2D` text/ticks | `UNAMBIGUOUS_FIX` | `CRITICAL` | Massive AOD burn-in/power and visual mismatch vs stock's black-background AOD color swap. Expressible with interactive (`AMBIENT alpha=0`) + ambient (`alpha=0, AMBIENT alpha=255`) `Group`s |
| `WRONG_AMBIENT` | Missing 3 AOD subdial center dots | `.subdial-hand.aod circle { r: 6; fill: color-a }` (`5.6px`, `#A4B4AE`) shown when hands hide (`chronograph/main.css:86,804`, `dials.defs:555-693`) | Subdial hands hide (`alpha=0`) with no AOD center dots | `UNAMBIGUOUS_FIX` | `MEDIUM` | Add 3 `11.2×11.2` `#FFA4B4AE` ellipses at subdial centers with `alpha="0"` and `AMBIENT alpha="255"` |
| `WRONG_DEFAULT` | Digital time zero-padding (12h & 24h) | 12h `"%I:%M %p"` (zero-padded `01..12`), 24h `"%R"` (zero-padded `00..23`) (`chronograph/main.css:363-369`) | `%d:%s` with `[HOUR_1_12]` / `[HOUR_0_23]` (unpadded `9:05`) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Use `[HOUR_1_12_Z]` and `[HOUR_0_23_Z]` |
| `WRONG_DEFAULT` | Date format & uppercase transform | `BestDateTimePattern("MMMd")` (non-zero-padded day) + `text-transform: uppercase` (`chronograph/main.css:353`, `ChronographWatchFaceService.java:627`) | `[MONTH_S] [DAY_Z]` (zero-padded) without `<Upper>` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Switch `[DAY_Z]` → `[DAY]` and wrap in `<Upper>` |
| `WRONG_FONT` | Tachymeter bezel, date & digital time font sizes | Bezel `22*0.9375=20.6px`, date/digital-time `28*0.9375=26.25px` (`chronograph/main.css:303,352`) | Bezel `18`/`17`, date `23`, digital time `24` | `UNAMBIGUOUS_FIX` | `LOW` | Slightly undersized (~2–3px smaller than stock) |
| `WRONG_COLOR` | `Birch` palette drift (`color-c`, `color-f`) | `color-c=#FF394132`, `color-f=#FF889988` (`classes2.dex` `jje` A16 Birch) | Ticks/text `#FF343B2D`, subdial ticks `#FF9BA79B`, `wx` icon `#FF485246` | `UNAMBIGUOUS_FIX` | `LOW` | Noticeable tint shift on subdial ticks (`#9BA79B` vs `#889988`) and dark foregrounds |
| `WRONG_WIDGET_INTERNAL` | `wx` slot opacity, uppercase, & `supportedTypes` | `opacity: 0.8` (`.static-complication` in `FullColor` `main.css:672`), uppercase (`complication.css:416`), `SHORT_TEXT\|WEIGHTED_ELEMENTS\|GOAL_PROGRESS\|RANGED_VALUE\|MONOCHROMATIC_IMAGE` | Full opacity `#FF343C2D`, no `<Upper>`, missing `WEIGHTED_ELEMENTS`, extra `LONG_TEXT`/`SMALL_IMAGE`/`PHOTO_IMAGE` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Apply `#CC394132`, `<Upper>`, and add `WEIGHTED_ELEMENTS` |
| `WRONG_GEOMETRY` | Hour/Minute hand dimensions | Stock `HourHand` `20×140` (`18.75×131.25px`), `MinuteHand` `16×180` (`15×168.75px`) (`main.css:110,115`) | `hour_hand` `27×139`, `minute_hand` `23×177` (includes shadow margin?) | `UNAMBIGUOUS_FIX` | `LOW` | Check `hour_hand.png`/`minute_hand.png` widths (wider than stock `18.75`/`15px` bodies, though shadow padding explains ~8px) |
| `WRONG_COLOR` | Center pinion dot in AOD | `.analog-hands-hole` `fill: color-black` (in `Default`); stays small hole `r=4→3.75px` (`main.css:126`) | `#FFD9E4D8` with no AOD variant (stays bright green-gray dot in AOD) | `UNAMBIGUOUS_FIX` | `LOW` | Dim/match black dial in AOD |
| `CONFIG_DIFF` | Missing `Z_BEZEL_STYLE` `ListConfiguration` | 4 bezel styles: `Tachymeter` (default), `Pulsometer`, `Telemeter (km)`, `Telemeter (mi)` (`xml/watch_face_chronograph:42-53`) | Hardcoded to `Tachymeter` only | `UNAMBIGUOUS_FIX` | `MEDIUM` | Purely visual bezel graphics — 100% expressible as a WFF v4 `ListConfiguration` |
| `CONFIG_DIFF` | Missing `ColorConfiguration` | 68 colorways (`xml/chronograph_colorway`, default index 15 = Birch) | None | `UNAMBIGUOUS_FIX` | `MEDIUM` | Expressible via WFF v4 `ColorConfiguration` |
| `WRONG_AMBIENT` | Digital time AM/PM uppercase | `<text id='text' text-transform="uppercase" />` (`chronograph/main.view:50`) | `[AMPM_STRING_SHORT]` without `<Upper>` | `UNAMBIGUOUS_FIX` | `LOW` | Wrap in `<Upper>` |
| `MISSING` | Interactive stopwatch / chronograph mode | Tap any subdial → enters chronograph mode with sweeping central chrono hand, Start/Stop/Reset/Exit buttons, digital timer & live tachymeter/telemeter/pulsometer readout (`ChronographWatchFaceService.java:408-517`, `chrono_overlay.defs`) | Time mode only (hour/min subdials static at 0) | `WFF_LIMITATION` | `HIGH` | Spec: `eventTriggerType.xsd:19-27` restricts `TAP` to `<Images>`/`<AnimatedImages>`/`<Photos>`/`<AnimationController>`; `launchElement.xsd:18-41` only launches shortcuts/apps; `sourceType.xsd` has no stopwatch source or mutable tap state. |
| `CONFIG_DIFF` | Missing layouts (`Bulb`, `Arcs`, `Arcs and Bulb`) | 4 layouts switching between slot 0, slot 1 bulb, and 4 corner arcs (`xml/watch_face_chronograph:11-41`) | Hardcoded to default `Default` layout (slot 0 only) | `WFF_LIMITATION` | `MEDIUM` | Spec: `sceneElement.xsd:45` places `ComplicationSlot` directly under `Scene` only (`listConfigurationElement.xsd:23-39`/`conditionElement.xsd:27-35` forbid it); `ListOption/@complicationSlotIds` is WFF v5 (`documents/5/userConfiguration/userConfigurationsElement.xsd:80-88`). |
| `CONFIG_DIFF` | `fixedComplicationDataSource=true` on slot 0 | Locked to Weather provider (`xml/watch_face_chronograph:57`) | User-editable `wx` slot (`EMPTY` default) | `WFF_LIMITATION` | `LOW` | Spec: `complicationSlotElement.xsd:55` has `isCustomizable="FALSE"`, but `defaultProviderPolicyElement.xsd:26-44` lacks system `WEATHER` and owner `EMPTY` default policy requires keeping slots editable. |
| `WRONG_WIDGET_INTERNAL` | `SweepSecondHand` smooth vs 1 Hz step | `SweepSecondHand` (smooth sweep) (`analog_clock.defs:13`) | `[SECOND] * 6` (1 Hz discrete tick) | `WFF_LIMITATION` | `LOW` | **FIXED**: uses `([SECOND] + [MILLISECOND] / 1000) * 6` (`sourceType.xsd:23-24`). |
| `WRONG_DEFAULT` | Default complication provider | Weather (`CWComplicationService`) | `defaultSystemProvider="EMPTY"` | `UNSURE_KEEP` | `LOW` | Intentional per owner policy |
| `EXTRA` | Unused `bf_*.png` & `second_hand.png` & redundant `bg.png` | None | Present in `res/` | `UNSURE_KEEP` | `LOW` | Unused assets |

---

---

### Rank 9: `concentric` (`concentric20` / `OrbitaWatchFaceService`)

#### 1. Stock Element Inventory
- **Canvas & Scale**: `section#unified-view-scaler { width: 456; height: 456; }` (`concentric20/main.css:6`). Scale to 450px = `0.986842`.
- **Configurations** (`xml/watch_face_concentric20`, `OrbitaWatchFaceService.java`):
  - `COLORWAYS`: `parent=xml/koru_default_colorway` (64 options, `jac.ag`). **Default**: `defaultOptionIndex=12` → **`C03` ("Porcelain")** (`jac.java:280`): `color-a=#E8E2D9`, `color-b=#C2BEB9`, `color-c=#73665E`, `color-d=#EFD0BA`.
  - `COMPLICATIONS_LAYOUT_STYLES`: 3 options (`Dials` [0 slots], `Dials and Arcs` [4 arc slots 3–6], `Half Dial` [3 bulb slots 0–2]). **Default**: `defaultOptionIndex=1` → **`Dials and Arcs`** (4 corner `ComplicationArc` slots).
  - `UserStyleFlavors`: 6 flavors (`Glacier Dials`, `Campari Half Dial`, `Ooze Dials & Arcs`, `Pebble Dials`, `Unicorn Half Dial`, `Jester Dials & Arcs`).
- **Concentric Clock Rings & Digital Readout (Default: `DialsAndArcs`)** (`concentric20/main.css:8-176,241-265`, `symbols/analog_clock.defs`):
  - `Clock.format-12h: '%02d'` (zero-padded in 12h & 24h), `GoogleSans-Clock-600` (`#hour-text`: `GoogleSans-Clock-500`).
  - **Minutes Ring**: `#indices-minutes` (`308×308` → `303.9px`, `color-b` `#C2BEB9` at `fill-opacity: 0.5`), 12 upright-counter-rotating digits `00..55` (`font-size: 20` → `19.7px`, `color-a` `#E8E2D9`). Swaps to simpler `_aod` ticks in AOD.
  - **Seconds Ring**: `#indices-seconds` (`456×456` → `450px`, `color-b` at `fill-opacity: 0.5`), 12 upright-counter-rotating digits `00..55` (`font-size: 20` → `19.7px`, `color-a` `#E8E2D9`) at radius `97%` (`r=211.5px`). **AOD**: **`#second-digits` fades to `opacity: 0; display: none`** (`main.css:53-54`), while `#indices-seconds.aod` shows static AOD ticks.
  - **Hour Text**: `#hour-text`, `x: 48%` (`216px`), `font-size: 112` (`110.5px`), `color-a` `#E8E2D9`.
  - **Minute Pill & Readout**: `#digital-time-container { x: -6 }`, `#minute-text` at `x: 73%+1` (`323.5px`), `font-size: 36` (`35.5px`), `color-a` `#E8E2D9`. `#rect-mask` black background (`x: 69%`, `50×80`, `rx=16, ry=30`). `#container` pill extending to right edge (`height: 80` → `78.9px`, `arc-width: 4` → `3.95px`, `color-b` `#C2BEB9` at `fill-opacity: 0.5`). **AOD**: **`#container` collapses and fades out, replaced by `#container-aod` (a `74px` → `73px` circle around ONLY the minute text, `arc-width: 4`, `color-b` at `0.5`)** + `#circle-mask` (`r=36` → `35.5px`) (`main.css:142,151-176,257-265`).
- **Complication Slots (`DialsAndArcs` — 4 Mid-Ring Arcs)** (`xml/watch_face_concentric20:47-110`, `main.css:180-197,308-309`, `symbols/complications.defs`):
  - Positioned **between** minute ring (`r=152px`) and outer second ring (`r=225px`): `ComplicationArc { width: 79%; height: 79%; }` → 450px: **`355.5×355.5px`** (`x=47.25, y=47.25`).
  - `arc-width: 4` → `3.95px`. Custom angles per quadrant (`main.css:190-196`):
    - Slot `3` (NE `q1`, Weather): `start=15, sweep=55` (`15..70°`).
    - Slot `4` (SE `q2`, Heart Rate): `angle=90 + start=23, sweep=55` (`113..168°`).
    - Slot `5` (SW `q3`, Distance): `angle=180 + start=15, sweep=63` (`195..258°`).
    - Slot `6` (NW `q4`, Cardio Load): `angle=270 + start=15, sweep=63` (`285..348°`).
  - `arc_supported_types`: `WEIGHTED_ELEMENTS|GOAL_PROGRESS|RANGED_VALUE|SHORT_TEXT`.
  - **Arc internals**: `class='color-c'` (`#73665E` progress arc), track `.complication-background-color { fill: #333333 }` (**HIDDEN for `short-text` and `long-text`** per `complication.css:268-269`!), `#comp-text { fill: color-a }` (`#E8E2D9`, `font-size: 20` → `19.7px`, uppercase), `.comp-image { fill: color-d }` (`#EFD0BA`), `#indicator { r: 6; fill: color-d }` (`#EFD0BA`, `5.9px`), `#indicator-background { r: 10 }` (`9.9px`).

#### 2. WFF Element Inventory (`watch-faces/concentric/src/main/res/raw/watchface.xml`)
- **Metadata**: `CLOCK_TYPE=DIGITAL`, `PREVIEW_TIME=10:09:36`.
- **UserConfigurations**: NONE.
- **Scene (`#FF000000`)**:
  - `[0]` `PartImage bg` (solid black).
  - `[1..4]` 4 Arc `ComplicationSlot`s (`arc0`..`arc3`) at `(48, 48, 355×355)`, angles `15..70`, `113..168`, `195..258`, `285..348`, `thickness=4`, `defaultSystemProvider="EMPTY"`, `supportedTypes="RANGED_VALUE SHORT_TEXT LONG_TEXT GOAL_PROGRESS WEIGHTED_ELEMENTS"`. **REVERTED/STRIPPED layouts**: identical barebones template with NO `Condition`, NO `WeightedStroke`, NO `Variant mode="AMBIENT"`.
  - `[5]` `Group minRing`: rotates `[MINUTE]*6 + [SECOND]/10`, `PartDraw` ticks (`AMBIENT alpha=140`) + 12 `PartText` digits `00..55` (`ringfont size=21 BOLD #FFF3EDE3`, no ambient variant).
  - `[6]` `Group secRing`: rotates `[SECOND]*6`, `PartDraw` ticks (`AMBIENT alpha=140`) + 12 `PartText` digits `00..55` (`ringfont size=21 BOLD #FFF3EDE3`, **no ambient variant!**).
  - `[7]` `DigitalClock` hour (`hh`, `117, 156, 200×134`, `facefont size=111 MEDIUM #FFF3EDE3`, `AMBIENT alpha=190`).
  - `[8]` `PartDraw` black rect mask (`298, 187, 56×77, rx=16, ry=30`, no ambient variant).
  - `[9]` `DigitalClock` minute (`mm`, `288, 195, 71×61`, `minfont size=36 BOLD #FFF3EDE3`, `AMBIENT alpha=190`).
  - `[10]` `PartDraw` pill outline (`286, 187, 164×77`, `RoundRectangle 210×77 rx=38`, `stroke=#FF6C6A66 thickness=3.6`, **no ambient variant**).

#### 3. Diff Table (`concentric`)

| Category | Element | Stock (450px) | WFF | Classification | Severity | Notes |
|---|---|---|---|---|---|---|
| `WRONG_WIDGET_INTERNAL` | All 4 Arc slots `GOAL_PROGRESS` transform expressions | Uses goal progress value/target (`complication.defs:502`) | Uses `[COMPLICATION.RANGED_VALUE_VALUE]` / `RANGED_VALUE_MIN` / `RANGED_VALUE_MAX`! | `UNAMBIGUOUS_FIX` | `CRITICAL` | **Broken at runtime**: Steps and any `GOAL_PROGRESS` provider stay stuck at 0%! |
| `WRONG_WIDGET_INTERNAL` | All 4 Arc slots `SHORT_TEXT` & `LONG_TEXT` draw arc track | `ComplicationArc.short-text`/`long-text #background-arc { display: none }` (`complication.css:268-269`) | Draws `#33FFFFFF` 4px `<Arc>` behind `SHORT_TEXT` and `LONG_TEXT` | `UNAMBIGUOUS_FIX` | `HIGH` | Reverted/stripped template draws unwanted arc behind text-only slots |
| `WRONG_WIDGET_INTERNAL` | All 4 Arc slots `WEIGHTED_ELEMENTS` omits `WeightedStroke` | Renders colored segments (`complication.defs:746-773`) | Draws only static `#33FFFFFF` empty track — no `<WeightedStroke>`! | `UNAMBIGUOUS_FIX` | `HIGH` | `WEIGHTED_ELEMENTS` complications render no colored segments |
| `WRONG_WIDGET_INTERNAL` | All 4 Arc slots `LONG_TEXT` template field | Renders `[COMPLICATION.TEXT]` (`complication.defs:823`) | Renders `[COMPLICATION.TITLE]` only | `UNAMBIGUOUS_FIX` | `HIGH` | Blank whenever `TITLE` is null; never displays `TEXT` |
| `WRONG_WIDGET_INTERNAL` | All 4 Arc slots `TextCircular` overflows slot & collides with arc/seconds ring | Inline with 355px arc (`complication.css:344-349`) | `TextCircular width="373" height="373"` inside `355×355` slot (`r=186.5px`, outside slot!) centered at middle of progress arc | `UNAMBIGUOUS_FIX` | `HIGH` | Clips outside slot bounds and overlaps both the progress arc and the outer seconds ring |
| `WRONG_COLOR` | All 4 Arc slots progress arc & track colors | Progress: `color-c` (`#FF73665E`), track: `#FF333333`, text: `color-a` (`#FFE8E2D9`), icon/indicator: `color-d` (`#FFEFD0BA`) (`concentric20/main.css:184-187`, `complications.defs:16`, `theme.css:7`, `jac.java:280`) | Progress & indicator: `#FFE8C3A0` (uses `color-d`ish instead of `color-c`!), track: `#33FFFFFF` | `UNAMBIGUOUS_FIX` | `HIGH` | Progress arc uses peach `color-d` instead of muted taupe `color-c` (`#73665E`), and track is white-translucent instead of `#333333` |
| `WRONG_AMBIENT` | All 4 Arc slots missing ambient variants | `ComplicationArc` swaps/dims in AOD (`concentric20/main.css:220-225`) | Zero `<Variant mode="AMBIENT">` on all 4 `ComplicationSlot`s | `UNAMBIGUOUS_FIX` | `HIGH` | Complications stay at full brightness in AOD |
| `WRONG_AMBIENT` | Outer `secRing` digits visible in AOD | `#second-digits .anim-lopower.anim-opacity { to: 0; display: none }` (`concentric20/main.css:53-54`) | 12 `secRing` `PartText` digits have NO ambient variant (stay at alpha `255` in AOD!) | `UNAMBIGUOUS_FIX` | `HIGH` | Second numbers remain fully bright in AOD instead of disappearing |
| `WRONG_AMBIENT` | Minute `#container` pill doesn't collapse to AOD circle | `#container` hides in AOD and `#container-aod` (`74px` → `73px` circle around minutes only, `arc-width=4`) + `#circle-mask` appear (`concentric20/main.css:142,151-176,257-265`) | Long pill `[10]` stays visible unchanged in AOD | `UNAMBIGUOUS_FIX` | `HIGH` | Expressible via `AMBIENT alpha="0"` on pill + AOD circle (`alpha="0"`, `AMBIENT alpha="255"`) |
| `WRONG_WIDGET_INTERNAL` | Missing `Condition`s (rating vs percentage, color ramp, null icon) & `<Upper>` | Rating dot only for `comp-rating`, `WeightedStroke` for color ramps, null-guarded icon, `<Upper>` (`complication.css:280-333`) | Dot drawn unconditionally on all `RANGED_VALUE`/`GOAL_PROGRESS`; no ramp; unguarded icon; no `<Upper>` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Reverted/stripped widget layout |
| `WRONG_COLOR` | Porcelain palette drift (`color-a`, `color-b`, `color-d`) | `color-a=#FFE8E2D9`, `color-b@0.5=#FF615F5C`, `color-d=#FFEFD0BA` (`jac.java:280` C03 Porcelain) | `#FFF3EDE3`, `#FF6C6A66`, `#FFE8C3A0` | `UNAMBIGUOUS_FIX` | `LOW` | Slightly brighter/warmer than exact `C03 Porcelain` constants |
| `WRONG_AMBIENT` | `minRing` digits missing ambient dimming | Stock dims/swaps `.aod-minutes` (`analog_clock.defs:12-17`) | No ambient variant on 12 `minRing` `PartText`s | `UNAMBIGUOUS_FIX` | `LOW` | Ticks dim to 140 while digits stay 255 |
| `CONFIG_DIFF` | Missing `ColorConfiguration` | 64 colorways (`xml/koru_default_colorway`, default index 12 = C03 Porcelain) | None | `UNAMBIGUOUS_FIX` | `MEDIUM` | Expressible via WFF v4 `ColorConfiguration` |
| `CONFIG_DIFF` | Missing `Dials` (0 slots) & `Half Dial` (3 bulb slots) layouts | 3 layouts switching 0 vs 4 arcs vs 3 bulbs (`xml/watch_face_concentric20:11-45`) | Hardcoded to default `DialsAndArcs` (4 arcs) | `WFF_LIMITATION` | `MEDIUM` | Spec: `sceneElement.xsd:45`, `listConfigurationElement.xsd:23-39`, `complicationSlotElement.xsd:35-56` forbid conditional slot sets in WFF v4 (`ListOption/@complicationSlotIds` is WFF v5). |
| `WRONG_WIDGET_INTERNAL` | `SweepSecondHand` smooth vs 1 Hz step | `SweepSecondHand` smooth rotation (`analog_clock.defs:126`) | `[SECOND] * 6` (1 Hz tick) | `WFF_LIMITATION` | `LOW` | **FIXED (N28)**: `secRing` uses `([SECOND] + [MILLISECOND] / 1000) * 6` (`sourceType.xsd:23-24`). |
| `WRONG_DEFAULT` | Default complication providers | Weather, Heart Rate, Distance, Cardio Load | `defaultSystemProvider="EMPTY"` | `UNSURE_KEEP` | `LOW` | Intentional per owner policy |
| `EXTRA` | Unused `ring_min.png`, `ring_sec.png`, `hour/minute/second_hand.png`, `bf_*.png`, `compfont.ttf` | None | Unused assets in `res/` | `UNSURE_KEEP` | `LOW` | Unused resources (rings are drawn with vector `PartDraw` lines) |

---

---

### Rank 10: `ink` (`TidalPoolWatchFaceService`)

#### Stock Element Inventory
- **Service / Builder:** `tidalpool/TidalPoolWatchFaceService.java` → `jhm.aa(this, 0, 0, jrp(10), 254)` → virtual canvas **`192 × 192`** (`scale = 2.34375`), `backgroundColor = #FF000000`, `watch_face_tidalpool.xml` (`res/Z9.xml`).
- **Tidal Pool Animation (`TidalPoolAnimationElement`, `jrp(9)`):**
  - 10 sprite-sheet pages (`R.drawable.anim_page_0..9`), `4×4` cells per page = **160 frames** looped over **`7000ms`** (~22.9 fps).
  - Transformed with `scale(0.5, 1.0)`, `translate(3.0 * scale, 0)`, and **continuously rotated with the second hand** (`((sec + ms/1000) / 60) * 360°` around canvas center)!
  - **Ambient (`jsf(14,15)`):** completely disabled (`enabled=false`, `opacity=0.0f`).
- **Dial Elements (`jrp(12)` → `jse(19)`):**
  - `TICK_STYLES` (**5 options**): `[0]` `Cardinal I` (**default**, `jaf.g`, `tickstyle_cardinal_i`), `[1]` `Cardinal II` (`jaf.h`), `[2]` `Cardinal III` (`jaf.i`), `[3]` `Hours I` (`jaf.j`), `[4]` `Hours II` (`jaf.k`).
- **Hands (`jrp(10)`):**
  - `jar.b` (min shadow), `jar.j` (standard hour hand — **interactive fill controlled by `FILL:Hour` Boolean, default On = solid fill; hollow outline in ambient**), `jar.a` (minute hand `8.2×212.1px`), `jar.e` (second hand `2.34px` + solid `9.4px` center dot).
- **Complication Slots (`jrp(11)`, `watch_face_tidalpool.xml` — ALL 4 ALWAYS ENABLED `initiallyEnabled=true`):**
  - Slot 0 (bottom): `(74.5, 120, 117.5, 163)/192` → **`(174.6, 281.25, 100.8×100.8)`**.
  - Slot 1 (top): `(74.5, 29, 117.5, 72)/192` → **`(174.6, 68.0, 100.8×100.8)`**.
  - Slot 2 (left): `(29, 74.5, 72, 117.5)/192` → **`(68.0, 174.6, 100.8×100.8)`**.
  - Slot 3 (right): `(120, 74.5, 163, 117.5)/192` → **`(281.25, 174.6, 100.8×100.8)`**.
  - `supportedTypes`: `bulb_supported_types` (6 types). Default: `fallback = -1` (EMPTY).
  - Renderer: standard `ikb` bulb (`google_sans_bold`), disc/track `csi.d(colorA, 30)` (**`#1EE4E4E4` in Cloud**), progress/icon **`#FFE4E4E4`**, text/title `#FFFFFFFF`.
- **Configurations (`watch_face_tidalpool.xml`):**
  - `COLORWAYS`: `four_colorway` (**35 options**), `defaultOptionIndex = 1` (**Cloud**: `#E4E4E4 / #FFFFFF / #B0B0B0 / #C5C5C5`).
  - `TICK_STYLES`: **5 options** (`Cardinal I` [default=0] .. `Hours II`).
  - `FILL:Hour`: Boolean (solid vs hollow hour hand).
  - `VISIBILITY:Second`: Boolean.
  - Flavors (5): `flavor_cloud`, `flavor_peach`, `flavor_aqua`, `flavor_watermelon`, `flavor_pear`.

#### WFF Element Inventory
- **Metadata:** `CLOCK_TYPE=ANALOG`, `PREVIEW_TIME=10:09:36`.
- **UserConfigurations:** **NONE**.
- **Scene (`#FF000000`):**
  - `PartImage bg.png` (non-black baked glow pixels, ambient `alpha=150`).
  - 10 `<Condition>` blocks switching `ink_anim_0..9` by `[SECOND] % 10 == 0..9` (static, no rotation, ambient `alpha=0`).
  - Synthetic `PartText` `12` `(115,-4,220×66)`, `3` `(351,192,140×66)`, `6` `(155,388,140×66)`, `9` `(-41,192,140×66)` (`size=36 BOLD`, `#FFC8CCD2`, ambient `alpha=220`).
  - 4 Bulb `ComplicationSlot`s (`0`=top `(175,68)`, `1`=bottom `(175,281)`, `2`=left `(68,175)`, `3`=right `(281,175)`, all `101×101`, `EMPTY`/`PHOTO_IMAGE`, 8 types):
    - **ALL 4 hardcoded to CYAN `#FF78D9EC` / `#1E78D9EC`** (disc, arcs, icons)! Includes opaque `#FF000000` backing disc behind `#1E78D9EC`, conditional `SHORT_TEXT`, proper `GOAL_PROGRESS_VALUE` expression, rating dot.
  - `AnalogClock (0,0,450,450)`:
    - `HourHand` `32×149` (`hour_hand.png` is **hollow white outline** — only 1127 non-trans pixels!), `x=209 y=91 pivotY=0.89933`, ambient `alpha=160`.
    - `MinuteHand` `10×218`, `x=220 y=27 pivotY=0.90826`, ambient `alpha=160`.
    - `SecondHand` `2×238`, `x=224 y=22 pivotY=0.85294 tintColor=#FFE8EAED`, ambient `alpha=0`.
  - Center dot `PartDraw 16×16` at `(217,217)` `#FFE8EAED` with `8×8` `#FF000000` center hole.

#### Diff Table (`ink`)

| Category | Element | Stock (450px) | WFF | Classification | Severity | Notes |
|---|---|---|---|---|---|---|
| `WRONG_COLOR` | All 4 complication slots accent color (`ikb`) | Default `Cloud` uses **`#FFE4E4E4` / `#1EE4E4E4`** (white/silver) | **Hardcoded cyan `#FF78D9EC` / `#1E78D9EC`** across all 4 slots! | `UNAMBIGUOUS_FIX` | `CRITICAL` | Completely wrong accent color for Cloud colorway; bind to `ColorConfiguration` (default `#E4E4E4`). |
| `WRONG_GEOMETRY` | Tidal pool animation rotation (`TidalPoolAnimationElement.e()`) | Rotates continuously with second hand `((sec + ms/1000)/60)*360°` around center (`225,225`) | `ink_anim_0..9` are stationary (never rotated with `[SECOND_MILLISECOND]`/`[SECOND]`) | `UNAMBIGUOUS_FIX` | `HIGH` | Wrap in `<Group pivotX="0.5" pivotY="0.5">` with `<Transform target="angle" value="[SECOND_MILLISECOND] * 6"/>` (or `<SecondHand>`). |
| `WRONG_AMBIENT` | `bg.png` baked glow in ambient (`jsf(14,15)`) | Background is pure `#FF000000` in ambient (`TidalPoolAnimationElement` opacity `0.0`) | `bg.png` contains baked glow pixels rendered at `alpha=150` in ambient | `UNAMBIGUOUS_FIX` | `HIGH` | Set `bg.png` ambient `alpha="0"` (or remove baked glow from `bg.png`). |
| `CONFIG_DIFF` | `COLORWAYS` (`four_colorway`) | 35 options, default idx 1 `Cloud` (`#E4E4E4/#FFFFFF/#B0B0B0/#C5C5C5`) | None (hardcoded `#C8CCD2`, `#E8EAED`, cyan `#78D9EC`) | `UNAMBIGUOUS_FIX` | `HIGH` | Add `ColorConfiguration` with stock `four_colorway` (default Cloud). |
| `CONFIG_DIFF` | `TICK_STYLES` (`jse(19)`) | 5 options: `Cardinal I` (default), `Cardinal II`, `Cardinal III`, `Hours I`, `Hours II` | None (hardcoded synthetic `12/3/6/9`) | `UNAMBIGUOUS_FIX` | `HIGH` | Expressible via `ListConfiguration` using stock `tickstyle_*` PNGs. |
| `WRONG_GEOMETRY` | Hour hand fill & `FILL:Hour` config (`jrp(12)`, `jar.j`) | `FILL:Hour` Boolean toggle (default `On` = solid fill interactive, hollow in ambient) | `hour_hand.png` is hollow even in interactive mode; no `FILL:Hour` toggle | `UNAMBIGUOUS_FIX` | `HIGH` | Add `BooleanConfiguration` toggling solid vs hollow hour hand (default solid interactive, hollow ambient). |
| `WFF_LIMITATION` | 160-frame 7s sprite-sheet animation (`TidalPoolAnimationElement`) | 160 frames at ~22.9fps from `anim_page_0..9` (4×4 sheets) | 10 frames switched at 1fps (`[SECOND] % 10`) | `WFF_LIMITATION` | `MEDIUM` | WFF v4 `<AnimatedImages>` / frame count has memory/APK budget limits; 10-frame loop is an acceptable approximation once rotated smoothly. |
| `CONFIG_DIFF` | `VISIBILITY:Second` | Boolean toggle On/Off (`izd(17)`) | None | `UNAMBIGUOUS_FIX` | `MEDIUM` | Add `BooleanConfiguration`. |
| `WRONG_GEOMETRY` | Center dot & second hand tail (`jar.e`) | Solid `9.4px` center dot (no hole); second hand tail `2.3px` | `16px` center dot with `8px` black hole; second hand tail `35px` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Solid `9–10px` center dot, trim second hand tail. |
| `WRONG_GEOMETRY` | Minute hand width (`jar.a`) | `8.2px` wide, tail `8.8px` | `10px` wide, tail `20px` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Slightly thicker than stock. |
| `WRONG_GEOMETRY` | Slot IDs 0/1 swapped (`watch_face_tidalpool.xml`) | Slot `0` = bottom, Slot `1` = top | `slotId="0"` = top, `slotId="1"` = bottom | `UNAMBIGUOUS_FIX` | `MEDIUM` | Bounds match to the pixel (`175,68` and `175,281`), just IDs 0 and 1 swapped. |
| `WRONG_DEFAULT` | `defaultSystemProviderType="PHOTO_IMAGE"` + extra `supportedTypes` | `bulb_supported_types` (6 types, NO `LONG_TEXT`/`PHOTO_IMAGE`) | 8 types; `defaultSystemProviderType="PHOTO_IMAGE"` on all 4 slots | `UNAMBIGUOUS_FIX` | `LOW` | Change `defaultSystemProviderType="SHORT_TEXT"` and trim `LONG_TEXT`/`PHOTO_IMAGE`. (Default `EMPTY` matches stock & owner rule.) |
| `WFF_LIMITATION` | Sprite sheet Glide async preloading / color blending | Dynamic `PorterDuff` / bitmap tinting of ink | Static pre-rendered frames | `WFF_LIMITATION` | `LOW` | **FIXED (N28)**: `bg` and `ink_anim_0..9` use `tintColor="[CONFIGURATION.themeColor.1]"` across all 35 `four_colorway` options. |
| `WRONG_GEOMETRY` | Synthetic `12/3/6/9` bounds (`y=-4`, `x=-41`, `x=351`) | `tickstyle_cardinal_i` bitmap | `PartText` boxes extend outside `0..450` | `UNSURE_KEEP` | `LOW` | Replace with stock `tickstyle_cardinal_i` when adding `TICK_STYLES`. |
| `MISSING` | Hand drop shadows (`jar.b/j`) | Stock shadow bitmaps | Omitted | `UNSURE_KEEP` | `LOW` | Subtle detail. |

---

---

### Rank 11: `analog_arcs` (`AnalogArcWatchFaceService`)

#### Stock Element Inventory
- **Service / Builder:** `analogarc/AnalogArcWatchFaceService.java` → `jhm.aa(this, 0, 0, iwy(15), 254)` → virtual canvas **`192 × 192`** (`scale = 2.34375`), `backgroundColor = #FF000000`, `watch_face_analog_arc.xml` (`res/Oc.xml`).
- **Dial Elements (`iwy(15)`, `ixi`, `ixj(1)`, `ixb(12)`):**
  - `TICK_STYLES` (2 options): `[0]` `Ring Indices` (**default**, `drawable/ring_indices`), `[1]` `Simple Indices` (`drawable/simple_indices`).
  - `numerals-id` (`drawable/numerals`, tinted `iqx.g()`): enabled ONLY in `Numerals 4` & `Numerals 2` layouts (`ixh(6)`, `ixa(20)`).
- **Hands (`iwy(15)`):**
  - `jar.b` (min shadow), `jar.f` (sec shadow).
  - `jar.m` (`jao(0)`): **HOLLOW hour hand** (`jar.h` outline `p=15, o=65, q=-7.5, stroke=1.5` = `35.2×152.3px`, `3.5px` stroke + `jar.i` 40%-alpha black inner `#66000000`; NO solid colored fill!).
  - `jar.a` (standard minute hand: `8.2px × 212.1px`, `#FFFFFFFF`).
  - `jar.e` (standard second hand: `2.34px`, solid `9.4px` center dot).
- **Complication Slots (`watch_face_analog_arc.xml`, 11 slots across 6 layouts; default `Max 4` idx 0 enables 8 slots):**
  - 4 Bulbs (`ikb`, `google_sans_bold`, `Max 4` overlay bounds on `192`):
    - Slot 0 (left): `(36, 75, 79, 118)` → **`(84.4, 175.8, 100.8×100.8)`** (default: Fitbit HR).
    - Slot 1 (top): `(75, 36, 118, 79)` → **`(175.8, 84.4, 100.8×100.8)`** (default: Fitbit Today).
    - Slot 2 (right): `(114, 75, 157, 118)` → **`(267.2, 175.8, 100.8×100.8)`** (default: Day&Date).
    - Slot 3 (bottom): `(75, 112, 118, 155)` → **`(175.8, 262.5, 100.8×100.8)`** (default: Fitbit Steps).
  - 4 Corner Arcs (`ijo` + `iwn(1)`, `google_sans_bold`, `arc_supported_types` = `WEIGHTED_ELEMENTS|GOAL_PROGRESS|RANGED_VALUE|SHORT_TEXT`, radius `85.0`=`199.2px` → **`398.4px` dia**, stroke `6.0`=`14.1px`, offset `13.5°`, sweep `63.0°` → NW `283.5..346.5°`, NE `13.5..76.5°`, SW `193.5..256.5°`, SE `103.5..166.5°`, icon+text `28.1px`, arc spans remaining degrees after text):
    - Slots 5..8 (NW, NE, SW, SE): quadrants `(0,0,96,96)` etc. (defaults: Solar, UV, Calories, Weather).
  - Other layouts also use Slot 4 (top linear `(49,44,143,58)` in `Minimal`) and Slots 9,10 (top/bottom wide arcs `153°` in `* Two` layouts).
- **Configurations (`watch_face_analog_arc.xml`):**
  - `COLORWAYS`: `four_colorway` (**35 options**), `defaultOptionIndex = 25` (**Stream**: `#B0E4EC / #9FE2EC / #00BCD6 / #DDFAFF`).
  - `COMPLICATIONS_LAYOUT_STYLES`: **6 options** (`Max 4` [default], `Max 2`, `Minimal 4`, `Minimal 2`, `Numerals 4`, `Numerals 2`).
  - `TICK_STYLES`: **2 options** (`Ring Indices` [default], `Simple Indices`).
  - `VISIBILITY:Second`: Boolean.

#### WFF Element Inventory
- **Metadata:** `CLOCK_TYPE=ANALOG`, `PREVIEW_TIME=10:09:36`.
- **UserConfigurations:** **NONE** (hardcoded Stream-like teal `#74989E` / `#B0E8EC` / `#4BCFE7`).
- **Scene (`#FF000000`):**
  - `bg.png` (black), synthetic `PartDraw` double ring (`364.3px` & `331.3px` dia, stroke `2.3px` `#74989E`) + 60 ticks (ambient `alpha=150`).
  - 4 Bulb `ComplicationSlot`s (`top (175,86,100×100)`, `right (265,175,100×100)`, `left (85,175,100×100)`, `bottom (175,264,100×100)`, `BoundingOval`, `EMPTY`, 8 types).
    - `SHORT_TEXT`: opaque `#FF191F23` disc, top icon `22px` `#B0E8EC`, **`TEXT` (`y=34 size=28`) ABOVE `TITLE` (`y=66 size=18` `#B0E8EC`)**, no `<Condition>`.
    - `RANGED_VALUE`: `Arc` `215..505°` (`thickness=6`), `#33FFFFFF`/`#B0E8EC`, no icon, no rating dot.
    - `GOAL_PROGRESS`: **uses `[COMPLICATION.RANGED_VALUE_VALUE]` / `_MIN` / `_MAX`**!
    - `WEIGHTED_ELEMENTS`: filled `#191F23` disc + icon/text/title (no arc segments!).
  - 4 Arc `ComplicationSlot`s (`arc_nw/ne/sw/se` at `10,10,430×430`, `BoundingArc w=430 thickness=30`, `285..345°` etc., `EMPTY`, `supportedTypes="SHORT_TEXT LONG_TEXT RANGED_VALUE GOAL_PROGRESS"` — **no `WEIGHTED_ELEMENTS`**).
    - `SHORT_TEXT`: `TextCircular` `w=406` `24px`, no icon.
    - `RANGED_VALUE`: `Arc` `w=414 thickness=12` `285..345°` (`#33FFFFFF`/`#B0E8EC`) + `TextCircular` `w=406` **`285..345°` drawn right on top of the arc**! No icon, no rating dot.
    - `GOAL_PROGRESS`: **uses `[COMPLICATION.RANGED_VALUE_VALUE]` / `_MIN` / `_MAX`**!
  - `AnalogClock (0,0,450,450)`:
    - `HourHand` `hour_hand.png` (`34×149`, hollow `#A4D3D9` outline + `#66000000` fill — matches `jar.m`!), `x=208 y=92 pivotY=0.89262`, ambient `alpha=160`.
    - `MinuteHand` `minute_hand.png` (`10×207`), `x=220 y=22 pivotY=0.98068`, ambient `alpha=160`.
    - `SecondHand` `second_hand.png` (`4×209`, `#4FD9F2`), `x=223 y=17 pivotY=0.99522`, ambient `alpha=0`.
  - Center dot `PartDraw 10×10` at `(220,220)` `#FF4BCFE7`.

#### Diff Table (`analog_arcs`)

| Category | Element | Stock (450px) | WFF | Classification | Severity | Notes |
|---|---|---|---|---|---|---|
| `WRONG_WIDGET_INTERNAL` | `GOAL_PROGRESS` in all 8 slots | Progress `value / target` (`ikb.y()`, `ijo.y()`) | Uses `[COMPLICATION.RANGED_VALUE_VALUE]` / `_MIN` / `_MAX` | `UNAMBIGUOUS_FIX` | `CRITICAL` | Goal progress arcs/rings never update on any bulb or arc slot. |
| `WRONG_WIDGET_INTERNAL` | Arc `RANGED_VALUE` / `GOAL` text/arc collision (`ijo`) | Icon + text occupy start of quadrant; arc spans remaining degrees (`D=af(), E=ag(D)`), no overlap | `TextCircular` (`285..345°`) and `Arc` (`285..345°`) overlap across the entire quadrant; no icon or rating dot | `UNAMBIGUOUS_FIX` | `HIGH` | Partition quadrant into icon + text slice and progress arc slice (like `adventure` WFF does). |
| `WRONG_WIDGET_INTERNAL` | Bulb `SHORT_TEXT` layout & colors (`ikb`) | Disc `csi.d(#B0E4EC, 30)` (`#1EB0E4EC`), `TITLE` above `TEXT`, both `#FFFFFFFF`, conditional layout | Opaque `#FF191F23` disc, **`TEXT` above `TITLE` (reversed)**, `TITLE` tinted `#B0E8EC`, no `<Condition>` | `UNAMBIGUOUS_FIX` | `HIGH` | Swap title/text order, fix disc & title color, add conditional layout. |
| `MISSING` | Arc `WEIGHTED_ELEMENTS` (`watch_face_analog_arc.xml`) | `arc_supported_types` includes `WEIGHTED_ELEMENTS` (no `LONG_TEXT`) | `arc_nw..se` omit `WEIGHTED_ELEMENTS` and include `LONG_TEXT` | `UNAMBIGUOUS_FIX` | `HIGH` | Add `WEIGHTED_ELEMENTS` to arc slots; remove `LONG_TEXT`. |
| `CONFIG_DIFF` | `COLORWAYS` (`four_colorway`) | 35 options, default `Stream` (`#B0E4EC / #9FE2EC / #00BCD6 / #DDFAFF`) | None (hardcoded `#74989E` / `#B0E8EC` / `#4BCFE7`, slightly off Stream hexes) | `UNAMBIGUOUS_FIX` | `HIGH` | Add `ColorConfiguration` with stock `four_colorway` (default Stream). |
| `CONFIG_DIFF` | 6 complication layouts (`watch_face_analog_arc.xml`) | `Max 4` (default), `Max 2`, `Minimal 4`, `Minimal 2`, `Numerals 4`, `Numerals 2` | Only `Max 4` | `WFF_LIMITATION` | `HIGH` | Spec: 11 distinct slot IDs exceed `sceneElement.xsd:45` `maxOccurs="8"`, and WFF v4 lacks `ListOption/@complicationSlotIds` (WFF v5, `documents/5/userConfiguration/userConfigurationsElement.xsd:80-88`). |
| `WRONG_GEOMETRY` | Arc radius, stroke & sweep (`iwn(1)`) | Dia `398.4px` (`85×2×2.34375`), stroke `14.1px` (`6×2.34375`), sweep `63°` (`283.5..346.5°` etc.), font `28.1px` | Dia `414px` (`+15.6px`), stroke `12px`, sweep `60°` (`285..345°`), font `24px` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Arcs pushed too close to bezel edge and 3° narrower. |
| `WRONG_WIDGET_INTERNAL` | Bulb `RANGED_VALUE` / `WEIGHTED_ELEMENTS` (`ikb`) | Track `#1EB0E4EC`, progress `#B0E4EC`, stroke `9.4px`, bottom icon + gap, rating dot (`21.1px`), segmented arc for `WEIGHTED_ELEMENTS` | Track `#33FFFFFF`, stroke `6px`, always `215..505°` with no icon or rating dot; `WEIGHTED_ELEMENTS` renders filled disc instead of arc | `UNAMBIGUOUS_FIX` | `MEDIUM` | Match standard `ikb` bulb template (`stroke 9px`, track `#1E`, icon + rating dot). |
| `CONFIG_DIFF` | `TICK_STYLES` (`ixi.a, ixi.b`) | 2 options: `Ring Indices` (default), `Simple Indices` | None (only synthetic Ring Indices) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Add `ListConfiguration` for Ring vs Simple indices. |
| `CONFIG_DIFF` | `VISIBILITY:Second` | Boolean toggle On/Off (`izd(17)`) | None | `UNAMBIGUOUS_FIX` | `MEDIUM` | Add `BooleanConfiguration`. |
| `WRONG_COLOR` | Second hand & center dot color | Stock `Stream`: `colorC=#00BCD6` / `colorD=#DDFAFF` | Hardcoded `#4FD9F2` / `#4BCFE7` (and `hour_hand.png` outline `#A4D3D9` vs `#B0E4EC`) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Tint hands from `ColorConfiguration` with exact Stream hexes. |
| `WRONG_GEOMETRY` | Bulb slot positions (`Max 4`) | Left `(84.4,175.8)`, Right `(267.2,175.8)`, Top `(175.8,84.4)`, Bottom `(175.8,262.5)`, `100.8×100.8` | Left `(85,175)`, Right `(265,175)`, Top `(175,86)`, Bottom `(175,264)`, `100×100` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Minor 1–2px offsets. |
| `WRONG_GEOMETRY` | Minute & second hand widths (`jar.a/e`) | Min `8.2px`, Sec `2.34px` | Min `10px`, Sec `4px` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Slightly thicker than stock `jar` hands. |
| `WRONG_AMBIENT` | Ambient `TextCircular` in arcs | Stock dims/maintains ambient cleanly | `arc_nw..se` `PartText` elements have no `<Variant mode="AMBIENT">` | `UNAMBIGUOUS_FIX` | `LOW` | Add ambient alpha variant for consistency. |
| `WFF_LIMITATION` | `WeightedElements` multi-color arc segments | `ijo.H()` / `ikb.H()` draws variable-count weighted segments | Uses `<WeightedStroke colors="[COMPLICATION.WEIGHTED_ELEMENTS_COLORS]" weights="[COMPLICATION.WEIGHTED_ELEMENTS_WEIGHTS]" .../>` (`weightedStrokeElement.xsd:26-49`) | `FIXED` | `LOW` | Inherent WFF v4 limitation. |
| `EXTRA` | Bulb `LONG_TEXT`/`PHOTO_IMAGE` + `top` `MONOCHROMATIC_IMAGE` default type | `bulb_supported_types` (6 types) | 8 types; `top` has `defaultSystemProviderType="MONOCHROMATIC_IMAGE"` | `UNAMBIGUOUS_FIX` | `LOW` | Trim extra types; default `EMPTY` matches owner rule. |
| `MISSING` | `ring_indices` bitmap vs synthetic `PartDraw` | `drawable/ring_indices` bitmap | Synthetic 2 rings + 60 ticks | `UNSURE_KEEP` | `LOW` | Synthetic rings are clean and tintable; check visual parity if refined. |

---

---

### Rank 12: `adventure` (`AdventureWatchFaceService`)

#### Stock Element Inventory
- **Service / Builder:** `adventure/AdventureWatchFaceService.java` → `jhm.aa(this, 0, 0, iwy(14), 254)` → virtual canvas **`192 × 192`** (`scale = 2.34375`), `backgroundColor = #FF000000`, `watch_face_adventure.xml` (`res/pL.xml`).
- **Color Palette Mapping (`iwu.java`, `ixd.java`):**
  - 7 Adventure-exclusive themes (`iwu.b`, where `ixd.m(iqx) == true`): `h(id, c0=f, c1=g, c2=l, c3=d)`:
    - `Radar`: `f=#8F9953, g=#76FF46, l=#E4E4E4, d=#EDFFAA`
    - `Submarine` (**schema default idx 1**): `f=#B0B0B0, g=#FF7572, l=#C7FF81, d=#E4E4E4`
    - `Cyborg`: `f=#FFCAED, g=#99F3FF, l=#E4E4E4, d=#D593FE`
    - `Sealab`: `f=#5397C2, g=#DCF085, l=#E4E4E4, d=#AEDFFF`
    - `Thermal`: `f=#EB6552, g=#FFFA86, l=#FFBAAF, d=#F99586`
    - `Voltage`: `f=#209857, g=#C7FF81, l=#E4E4E4, d=#73E1A5`
    - `Ocean Research`: `f=#DBFAEE, g=#FF8A00, l=#E4E4E4, d=#B0F1D9`
  - Plus 35 standard `jac.b()` colorways (`adventure_colorway` = **42 total options**).
- **Dial Elements (Digital Arcs layout — `ive(4)`, `iwl(8..18)`):**
  - `cardinal_ticks` (`res/cx.png`): tint `d()` (or `l()` for std).
  - `small_ticks` (`res/JM.png`): tint `f()` (or `d()` for std).
  - `arc_style_markers` (`res/BF.png`): tint `0.3×` RGB of `d()`.
  - `inner_outlines_digital` (`res/IG.png`): tint `0.3×` RGB of `d()`; hidden in ambient, swapped to `inner_outlines_aod` (`res/T9.png`).
  - `cardinal_markers_digital` (`res/QP.png`): tint `d()` (or `g()` for std); hidden in ambient.
  - `meridian` (`res/zR1.png`): tint `0.8×` RGB of `d()`; hidden in ambient & 24h mode.
- **Digital Clock & Labels (`fmm(18,20)`, `iwy(0,1,2)`, `ixd`, `AdventureTimeElement`):**
  - `digital-time-id` (`StandardTimeElement`, `eiu.b="h:mm"` / `eiu.a="HH:mm"`): `ixd.a = (49, 45, 143, 87)` → **`(114.8, 105.5, 220.3, 98.4)`**, font `GoogleSansMono_spac_-0.05.ttf`, size `36.0` (**`84.4px`**), color `g()` (for Thermal `#FFFA86`, Submarine `#FF7572`).
  - `meridian-text-id`: `ixd.i = (91, 30, 101, 42)` → **`(213.3, 70.3, 23.4, 28.1)`**, font `GoogleSansMono.ttf`, size `8.0` (**`18.75px`**), `#FF000000`, hidden in 24h & ambient.
  - `day-text-id`: `ixd.g = (26, 93, 48.76, 99.53)` → **`(60.9, 218.0, 53.3, 15.3)`**, `GoogleSansMono.ttf` `18.75px`, uppercase `EEE`, color `d()` (`#F99586` Thermal).
  - `digital-mode-id`: `ixd.f = (62, 93, 121, 100)` → **`(145.3, 218.0, 138.3, 16.4)`**, `"DIGITAL MODE"`, `GoogleSansMono.ttf` `18.75px`, color `d()`, **hidden in ambient** (`iwk(14,15)`).
  - `date-text-id`: `ixd.h = (133, 93, 166, 100)` → **`(311.7, 218.0, 77.3, 16.4)`**, uppercase `MMMd` (no leading zero on day), `GoogleSansMono.ttf` `18.75px`, color `d()`.
- **Analog Hands (Analog layouts `0,1,2`, `iwm`):** `adventure_hour_hand` `(92,36,100,96)`, `adventure_minute_hand` `(92,22,100,96)`, `adventure-second-hand` line `69.25` + center rings/dots.
- **Complication Slots (Digital Arcs default layout idx 4; 8 slots total across all layouts):**
  - 2 Bulbs (`iwt`, font `google_sans_mono`, stroke `2.0`=`4.69px`, score dot `6.0`=`14.1px` black fill + `g()` stroke `1.0`=`2.34px`, fill bg `csi.d(d(), 30)`, text/icon = `g()`, progress arc = `d()`):
    - Slot 2 (SW): `(42, 108, 86, 152)/192` → **`(98.4, 253.1, 103.1, 103.1)`** (default: Fitbit HR).
    - Slot 3 (SE): `(106, 108, 150, 152)/192` → **`(248.4, 253.1, 103.1, 103.1)`** (default: Fitbit Steps).
  - 4 Arcs (`iwr` / `iwn(0)` / `iwp`, font `google_sans_mono`, radius `81.0`=`189.8px` → `379.7px` dia, stroke `1.0`=`2.34px`, offset `18°`, sweep `54°` → NW `288..342°`, NE `18..72°`, SW `198..252°`, SE `108..162°`, text/icon `9.0`=`21.1px` color `g()`, progress arc `d()`, track `0.3×d()`, indicator dot `1.5/1.0`=`7.0/4.7px` dia for rating & `1.75/0.75`=`8.2/3.5px` dia for percent/goal):
    - Slots 4, 5, 6, 7: `(12,12,96,96)`, `(96,12,180,96)`, `(12,96,96,180)`, `(96,96,180,180)` (defaults: Solar, UV, Calories, MoonPhase).
- **Configurations (`watch_face_adventure.xml`):**
  - `COLORWAYS`: `adventure_colorway` (**42 options**), `defaultOptionIndex = 1` (`Submarine`).
  - `COMPLICATIONS_LAYOUT_STYLES`: **5 options** (`Analog Minimal`, `Analog Max`, `Analog Arcs`, `Digital`, `Digital Arcs` [default=4]).
  - Flavors (6): `flavor_radar_digital_arcs`, `flavor_cyborg_analog_arcs`, `flavor_sealab_analog_minimal`, `flavor_voltage_digital`, `flavor_submarine_analog_max`, `flavor_thermal_digital_arcs`.

#### WFF Element Inventory
- **Metadata:** `CLOCK_TYPE=DIGITAL`, `PREVIEW_TIME=10:09:36`.
- **UserConfigurations:** `ColorConfiguration id="themeColor" defaultValue="thermal"` (7 options, single color each: `radar=#EDFFAA`, `submarine=#E4E4E4`, `cyborg=#D593FE`, `sealab=#AEDFFF`, `thermal=#FF7B78`, `voltage=#73E1A5`, `ocean=#B0F1D9`).
- **Scene (`#FF000000`):**
  - `bg.png` (black), synthetic tick lines (`#E4E4E4`/`#BCBCBC`, ambient `alpha=140`), inner circle & crosshairs (`#424242`), 3 cardinal dots (`#E4E4E4`) + 8 arc-marker dots (`#444444`), top `triangle.png` (`216,27,18×14`, `#E6E6E6`).
  - 4 filled rounded-rect pills: AM/PM (`206,71,38×27`, `#B8B8B8`), Day (`58,211,59×28`, `#444444`), Mode (`133,210,162×30`, `#444444`), Date (`310,211,80×28`, `#444444`) — all stay visible in ambient (`alpha=150`).
  - `PartText` AM/PM (`facefont` `18px` `#000000`), Day (`facefont` `18px` `#D8D8D8`), `"DIGITAL MODE"` (`facefont` `18px` `#D8D8D8`), Date `[MONTH_S] [DAY_Z]` (`facefont` `18px` `#D8D8D8`).
  - `DigitalClock`: `TimeText format="hh:mm" hourFormat="SYNC_TO_DEVICE"` at `x=65 y=109 w=320 h=90`, `clockfont` `size=87`, color `[CONFIGURATION.themeColor.0]`.
  - 2 Bulb `ComplicationSlot`s (`0` at `95,250,108×108`, `1` at `245,250,108×108`, `EMPTY`, disc `#1B1212`, arc `#ECECEC`/`#242424` `thickness=4.5`, text/icon `themeColor.0` in `monofont`).
  - 4 Arc `ComplicationSlot`s (`arc0..arc3`, `BoundingArc` `w=382`, `thickness=20`, angles `288..342`, `18..72`, `198..252`, `108..162`, `EMPTY`, text/icon `themeColor.0` `19px`/`17px`, arc `#ECECEC`/`#383838` `thickness=2.5`, rating dot `12/8px`).
- **Res Assets:** Unused `drawable-nodpi/bf_0..9.png`, `bf_colon.png`; `font/clockfont.ttf`, `facefont.ttf`, `monofont.ttf`.

#### Diff Table (`adventure`)

| Category | Element | Stock (450px) | WFF | Classification | Severity | Notes |
|---|---|---|---|---|---|---|
| `WRONG_COLOR` | All 7 theme colors (`iwu.java`) | 4-channel palettes, e.g. `Thermal`: time/comp `g()=#FFFA86`, ticks/labels/arcs `d()=#F99586`, small ticks `f()=#EB6552`; `Radar`: `g()=#76FF46`, `d()=#EDFFAA`; `Submarine`: `g()=#FF7572`, `d()=#E4E4E4` | Single color per option using `d()` for 6 themes and wrong `#FF7B78` (Watermelon) for `Thermal`; dial/pills/arcs hardcoded grey (`#E4E4E4`, `#444444`, `#ECECEC`, `#1B1212`) | `UNAMBIGUOUS_FIX` | `CRITICAL` | Store all 4 channels in `ColorConfiguration` `colors="c0 c1 c2 c3"` and bind time/comps to `.1`, ticks/labels/arcs to `.3`, small ticks to `.0`, etc. |
| `WRONG_DEFAULT` | Default colorway (`watch_face_adventure.xml`) | `defaultOptionIndex = 1` (`Submarine`); `Flavor[0]` = `Radar` | `defaultValue="thermal"` (index 4, flavor #6) | `UNAMBIGUOUS_FIX` | `HIGH` | Should default to `submarine` (or `radar` per Flavor 0, not `thermal`). |
| `WRONG_FONT` | Day / `"DIGITAL MODE"` / Date / AM-PM (`iwy(0..2)`, `fmm(20)`) | `GoogleSansMono.ttf` `18.75px` (`8.0 * 2.34375`) | Uses `facefont` (`18px`) instead of `monofont` (already bundled!) | `UNAMBIGUOUS_FIX` | `HIGH` | `monofont.ttf` is already in `res/font/` and used in complications. |
| `WRONG_AMBIENT` | Ambient hiding (`iwl`, `iwk`, `iwx`, `iwz`) | Hides `"DIGITAL MODE"`, `meridian` pill + `AM/PM`, `cardinal_markers_digital`, swaps `inner_outlines_digital` → `inner_outlines_aod` | Keeps `"DIGITAL MODE"`, `AM/PM`, all 4 pills, triangle, and ticks visible at `alpha=140–200` | `UNAMBIGUOUS_FIX` | `HIGH` | Add `<Variant mode="AMBIENT" target="alpha" value="0"/>` to hidden elements. |
| `WRONG_GEOMETRY` | 12h time & date formatting (`StandardTimeElement`, `AdventureTimeElement`) | `eiu.b = "h:mm"` (no leading zero in 12h), `meridian` hidden in 24h; date = `MMMd` uppercase (no leading zero on day) | `format="hh:mm"` (shows `01:09` in 12h), `AM/PM` always shown even in 24h; date uses `[DAY_Z]` (leading zero `08`) | `UNAMBIGUOUS_FIX` | `HIGH` | Condition on `[IS_24_HOUR_MODE]` for `HH:mm` vs `h:mm` and hide AM/PM in 24h; use `[DAY]` instead of `[DAY_Z]`. |
| `CONFIG_DIFF` | Missing 4 layouts (`watch_face_adventure.xml`) | 5 layouts: `Analog Minimal`, `Analog Max`, `Analog Arcs`, `Digital`, `Digital Arcs` (default=4) | Only `Digital Arcs` | `WFF_LIMITATION` | `HIGH` | Spec: `sceneElement.xsd:45`, `listConfigurationElement.xsd:23-39`, `complicationSlotElement.xsd:35-56` forbid conditional slot counts in WFF v4 (`ListOption/@complicationSlotIds` is WFF v5). |
| `CONFIG_DIFF` | Missing 35 standard colorways (`adventure_colorway`) | 42 total colorways (7 exclusive + 35 standard `jac.b()`) | 7 options only | `UNAMBIGUOUS_FIX` | `MEDIUM` | Expand `ColorConfiguration` to include standard colorways. |
| `WRONG_GEOMETRY` | Bulb slot bounds (`watch_face_adventure.xml` idx 4) | SW `(98.4, 253.1, 103.1×103.1)`, SE `(248.4, 253.1, 103.1×103.1)` (`42..86`, `106..150`, `108..152` / 192) | SW `(95, 250, 108×108)`, SE `(245, 250, 108×108)` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Off by `3–5px` in position and `+5px` diameter. |
| `WRONG_GEOMETRY` | Digital time rect & size (`fmm(18)`, `ixd.a`) | `(114.8, 105.5, 220.3×98.4)`, `GoogleSansMono_spac_-0.05.ttf`, `84.4px` (`36 * 2.34375`) | `(65, 109, 320×90)`, `clockfont` `87px` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Slightly oversized (`87` vs `84.4px`) and wider box (`320` vs `220px`). |
| `WRONG_WIDGET_INTERNAL` | Bulb fill & progress colors (`iwt.java`) | Fill disc `csi.d(d(), 30)` (`11.8%` alpha), progress arc `d()`, track `csi.d(d(), 30)` | Hardcoded `#FF1B1212` fill, `#FFECECEC` progress, `#FF242424` track | `UNAMBIGUOUS_FIX` | `MEDIUM` | Bind to colorway channels instead of hardcoded greys/maroon. |
| `WRONG_WIDGET_INTERNAL` | Arc progress/track colors & dot (`iwr`, `iwp`) | Progress `d()`, track `0.3×d()`, text/icon `21.1px` (`9*2.34375`), dot `7.0/4.7px` (rating) & `8.2/3.5px` (percent/goal end-cap dot `ad()`) | Hardcoded `#ECECEC`/`#383838`, text `19px`/icon `17px`, dot `12/8px` (rating only, no end-cap dot on percent/goal) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Dot nearly 2× stock size; hardcoded track/progress colors; missing end dot on percent/goal. |
| `WRONG_GEOMETRY` | Day / Mode / Date pill boxes (`inner_outlines_digital`) | Stock uses `inner_outlines_digital` outline artwork (`res/IG.png`) tinted `0.3×d()` | WFF draws solid `#FF444444` filled rounded rects behind Day, Mode, Date | `UNSURE_KEEP` | `MEDIUM` | Visual approximation of `inner_outlines_digital`; verify against `res/IG.png` before changing. |
| `WRONG_GEOMETRY` | Arc `SHORT_TEXT` / diameter (`iwr`, `iwn(0)`) | Arc dia `379.7px` (`81×2×2.34375`), stroke `2.34px` (`1×2.34375`), `icon+text` font `21.1px` (`9×2.34375`) | Arc dia `382px`, stroke `2.5px`, `TextCircular` `19px` / icon `17px` | `UNAMBIGUOUS_FIX` | `LOW` | Slight sizing drift on arc diameter and icon/text sizes. |
| `WFF_LIMITATION` | `AdventureWatchFaceService` accessibility date label | Dynamic `ContentDescriptionLabel` for date | Not expressible in WFF | `WFF_LIMITATION` | `LOW` | Minor accessibility feature. |
| `EXTRA` | Unused `drawable-nodpi/bf_*.png` | None | 11 unused bitmap font PNGs (`bf_0..9`, `bf_colon`) | `UNAMBIGUOUS_FIX` | `LOW` | Dead assets in `res/drawable-nodpi/`. |
| `EXTRA` | Extra `supportedTypes` (`LONG_TEXT`, `PHOTO_IMAGE`) | Bulbs: 6 types; Arcs: 4 types | Bulbs: 8 types; Arcs: 5 types (adds `LONG_TEXT`) | `UNAMBIGUOUS_FIX` | `LOW` | Trim to stock `bulb_supported_types` / `arc_supported_types`. (Default `EMPTY` matches owner rule.) |

---

---

### Rank 13: `curry` ← `scanalog` (`SCAnalogWatchFaceService`)

#### 1.1 Stock Element Inventory
- **Canvas**: `480×480` (`main.css:2`, scale `450/480 = 0.9375`). Background `#000000` (`theme.css:17`).
- **Configurations** (`res/8Y.xml`, `SCAnalogWatchFaceService.java`, `defpackage/jpj` in `classes2.dex`):
  - `COLORWAYS` (`ColorUserStyleSetting`, `defaultOptionIndex = 0`, 40 options in XML; 42 in `jpj`):
    - Default (`[0]`, `Curry` / `id_scanalog_color_A01`): `color-a = #FEFAF3`, `color-b = #E7E0D3`, `color-c = #A79B93`, `color-d = #F0795A`. (Note: `theme.css:25-30` fallback has `#C2C6D2 / #A79B93 / #E7E0D3 / #F0795A`.)
    - `[1]` `Guard` (`id_scanalog_color_A02`): `#FFF7E8 / #E7E0D3 / #A79B93 / #C2C6D2`.
    - 38 additional colorways (`Fog`..`Vermillion`).
  - `COMPLICATIONS_LAYOUT_STYLES`: none (single default layout `"0"`).
  - `UserStyleFlavors`: 4 flavors (`flavor_curry_scanalog`, `flavor_redeye_scanalog`, `flavor_moonstone_scanalog`, `flavor_guard_scanalog`).
- **Dial Elements** (`main.view:17-22`, `main.css:11-14`):
  - `#dial-hours`: `416×416` centered (`390×390` in 450px, `images/dial_hours.png`, `fill: color-b = #E7E0D3`, alpha 255). Contains 60 outer ticks + numerals `1..12`.
  - `#dial-minutes`: `256×195` at `(50%, 50%+30.5)` (`240×182.8` centered at `(225, 253.6)` in 450px, `images/dial_minutes.png`, `fill: color-c = #A79B93`, ticks at ~50% alpha, numerals `10..50` at 100% alpha).
- **Center Static Date + Digital Time** (`main.view:28-50`, `main.css:30-41,95-103`):
  - `.center-complication-container`: `x=50%, y=50%-88` (`y_center = 152 → 142.5px`), `h=128` (`120px`), `w=100%`.
  - `#date` (`DateText`, format `%m-%d`): `y=50%-18` (`134 → 125.6px` baseline), `font-family: GoogleSansFlex-600_RW100`, `font-size: 28` (`26.25px`), `fill: color-d (#F0795A)`.
  - `#time` / `#time-aod` (`DateText`, `text-transform: uppercase`, same font/size/color): `y=50%+10` (`162 → 151.9px` baseline).
    - 12h interactive: `%I:%M:%S %p` (zero-padded hour `01..12`); 12h AOD: `%I:%M %p`.
    - 24h interactive: `%T` (`%H:%M:%S`, zero-padded `00..23`); 24h AOD: `%R` (`%H:%M`).
  - `#a11y-date-time-tap-region`: TalkBack content description region (`SCAnalogWatchFaceService.java:95-123`).
- **Analog Clock & Hands** (`symbols/analog_clock.defs`, `main.css:16-28`):
  - `HourHand` (`Hand.zero-angle: 180`): rounded capsule SVG `x=-8, y=-9, w=16, h=143` → 450px: `w=15.0, h=134.1`, tip `125.6px` (`y=99.4`), tail `8.44px` (`pivotY=0.9371`), `fill: color-a (#FEFAF3)`.
  - `MinuteHand`: rounded capsule SVG `x=-4, y=-9, w=8, h=181` → 450px: `w=7.5, h=169.7`, tip `161.25px` (`y=63.75`), tail `8.44px` (`pivotY=0.9503`), `fill: color-a (#FEFAF3)`.
  - `SweepSecondHand`: same geometry `8×181` → `7.5×169.7`, `fill: color-d (#F0795A)`, smooth sweep, fades to `opacity: 0` in AOD.
  - `#analog-hands-pinion`: circle `r=10` (`9.375px`, dia `18.75px`), `fill: color-d (#F0795A)`.
  - `#analog-hands-hole`: circle `r=5` (`4.69px`, dia `9.375px`), black.
- **Complication Slots** (`res/8Y.xml`, `symbols/complications.defs`, `main.css:35-93`, `widgets/complication.css`):
  - **Slot `0` (`complication-0`, `ComplicationLinear`)**: fixed Weather (`CWComplicationService` / `WeatherProviderService`), `linear_supported_types` (`SHORT_TEXT|WEIGHTED_ELEMENTS|GOAL_PROGRESS|RANGED_VALUE|MONOCHROMATIC_IMAGE`). Bounds in XML `168..312, 159..204` (`157.5..292.5, 149.1..191.25`); CSS `#complication-0 { x: 50%; y: 50%+20; width: 118; height: 20; anchor: top-middle; fill: color-d }` → 450px: `x=169.7, y=161.25, w=110.6, h=18.75`, `font-size: 28` (`26.25px`), `#image-container { display: discard }` (no icon!), `#tap-region { display: discard }` (non-tappable!).
  - **Slots `1..4` (`complication-1..4`, `ComplicationArc`, classes `q1`/`q2`/`q3`/`q4`)**: inside `#arcs-complication-container { w: 466; h: 466 }` (`436.9px`), `ComplicationArc { x: 8; y: 8; w: 100%-16; h: 100%-16 }` → `450px` in 480px = `421.875px` dia in 450px. `start-angle: 15, sweep-angle: 60` per quadrant (`q1=15..75° NE`, `q2=105..165° SE flipped`, `q3=195..255° SW flipped`, `q4=285..345° NW`).
    - Supported types: `WEIGHTED_ELEMENTS|GOAL_PROGRESS|RANGED_VALUE|SHORT_TEXT`.
    - Default providers: `1` (NE) Cardio Load, `2` (SE) Steps, `3` (SW) Heart Rate, `4` (NW) Calories.
    - Internals: `arc-width: 16` (`15.0px`) interactive → `8` (`7.5px`) in AOD; progress/arc `fill: color-d (#F0795A)`; `#background-arc { fill: color-d; fill-opacity: 0.3 }`; `textArc { font-family: GoogleSansFlex-700_RW100; fill: color-a (#FEFAF3); font-size: 24 (22.5px) }` (AOD `GoogleSansFlex-500_R55_W100`); `image-container { 24×24 → 22.5×22.5 }`; rating (`ranged-value.comp-rating`): `#indicator-background r=11 (10.3px) black` + `#indicator r=9 (8.4px) color-a (#FEFAF3)` + `#split-effect-indicator-background`, scaled to `0.5` in AOD; `SHORT_TEXT`/`LONG_TEXT`/`MONOCHROMATIC_IMAGE`: `#arc-background arc { start-angle: 14; sweep-angle: 62; arc-width: 32 (30px); opacity: 0.3; fill: color-d }`; `comp-layout-icon-title #comp-text { fill-opacity: 0.5 }`.

#### 1.2 WFF Element Inventory (`watch-faces/curry/src/main/res/raw/watchface.xml`)
- **Metadata**: `CLOCK_TYPE=ANALOG`, `PREVIEW_TIME=10:09:36`.
- **UserConfigurations**: NONE.
- **Scene** (`#FF000000`):
  - `PartImage`: `bg` (`450×450`, solid black `#000000`).
  - `PartDraw` (outer ticks): 60 `Line`s (`#FFE7E0D3`, thickness `3.8`/`3.0`, AOD `alpha=180`).
  - `PartDraw` (inner ticks): 42 `Line`s (`#80A79B93`, thickness `3.5`/`2.8`, AOD `alpha=150`).
  - 12 `PartText` outer hour numerals `1..12` (`facefont` size `26` BOLD `#FFE7E0D3`, AOD `alpha=180`) + 9 `PartText` inner minute numerals `10..50` (`facefont` size `18` BOLD `#FFA79B93`, AOD `alpha=150`).
  - Date `PartText` (`x=140, y=103, w=170, h=28`, `facefont` 26 BOLD `#FFF0795A`, `[MONTH_Z]-[DAY_Z]`, AOD `alpha=220`).
  - Digital Time `Condition` (`c12` / `c24`, `x=95, y=129, w=260, h=28`, `facefont` 26 BOLD `#FFF0795A`): 12h uses `[HOUR_1_12]:[MINUTE_Z]:[SECOND_Z] [AMPM_STRING_SHORT]` (AOD hides seconds, `alpha=220`); 24h uses `[HOUR_0_23]:[MINUTE_Z]:[SECOND_Z]`.
  - `ComplicationSlot` `wx` (`x=174, y=156, w=111, h=28`, `BoundingBox`, default `EMPTY`, types `SHORT_TEXT LONG_TEXT MONOCHROMATIC_IMAGE SMALL_IMAGE PHOTO_IMAGE RANGED_VALUE GOAL_PROGRESS`, color `#FFED7859`, font `facefont` 26/24 BOLD).
  - `ComplicationSlot` `rim0` (NW `285..345°`), `rim1` (NE `15..75°`), `rim2` (SE `105..165°`), `rim3` (SW `195..255°`): `BoundingArc` `422×422` thickness `22`, default `EMPTY`, types `SHORT_TEXT LONG_TEXT RANGED_VALUE GOAL_PROGRESS WEIGHTED_ELEMENTS`. Text `compfont` 22 BOLD `#FFFFFFFF`, icon `18×18` tint `#FFF87E5E`, progress arc `thickness=15` `#FFF87E5E`, track `#FF4B261B`. On `rim0`/`rim2`/`rim3`, `RANGED_VALUE` rating (`==1`) renders black+white dot (`22px`/`16px`); on `rim1`, rating renders a 2nd `#FFFFB88A` progress arc instead of a dot! No `#arc-background` pill behind `SHORT_TEXT`/`LONG_TEXT`, no `[COMPLICATION.TITLE]`, no AOD arc-width change.
  - `AnalogClock`: `HourHand` (`hour_hand` `15×134` `#FDF9F1`, `x=218, y=99, pivotY=0.94030`), `MinuteHand` (`minute_hand` `8×170`, `x=221, y=64, pivotY=0.94706`), `SecondHand` (`second_hand` `8×170`, `x=221, y=64, pivotY=0.94706`, `tintColor=#FFF0795A`, AOD `alpha=0`, no `<Sweep>`).
  - Pinion `PartDraw` (`x=215, y=215, w=20, h=20`): outer `#FFF0795A` `20×20`, inner `#FF000000` `10×10`.
- **Fonts/Drawables**: `facefont.ttf` (Google Sans Flex w=190), `compfont.ttf` (w=200); unused `drawable-nodpi/bf_0..9.png`, `bf_colon.png`.

#### 1.3 Diff Table (`curry` vs `scanalog`)

| Category | Element | Stock (450px) | WFF | Classification | Severity | Notes |
|---|---|---|---|---|---|---|
| `WRONG_WIDGET_INTERNAL` | `rim1` `RANGED_VALUE` rating (`type==1`) | Indicator dot (`#indicator-background` r=10.3px black + `#indicator` r=8.4px `#FEFAF3`) (`main.css:76-79`) | Draws a 2nd `#FFFFB88A` `<Arc>` (`Transform endAngle`), no indicator dot (unlike `rim0`/`rim2`/`rim3`) | `UNAMBIGUOUS_FIX` | `CRITICAL` | Copy/paste bug on NE arc slot only |
| `CONFIG_DIFF` | `UserConfigurations` (`COLORWAYS`) | 40 `ColorOption`s in `res/8Y.xml:11-95` (default `Curry`: `#FEFAF3/#E7E0D3/#A79B93/#F0795A`) | `UserConfigurations`: NONE (hardcoded single palette) | `UNAMBIGUOUS_FIX` | `HIGH` | Expressible via `<ColorConfiguration>` in WFF v4 |
| `WRONG_WIDGET_INTERNAL` | `rim0..3` `SHORT_TEXT` / `LONG_TEXT` background | `#arc-background arc { start-angle: 14; sweep-angle: 62; arc-width: 32 (30px); opacity: 0.3; fill: color-d }` (`main.css:85-89`) | No background arc pill drawn at all | `UNAMBIGUOUS_FIX` | `HIGH` | Missing translucent pill behind arc text |
| `WRONG_COLOR` | `rim0..3` & `wx` palette colors | `color-a=#FEFAF3`, `color-d=#F0795A`, track `30% color-d` (`#4DF0795A`) (`jpj` in `classes2.dex`, `main.css:47,52,60`) | `wx` uses `#FFED7859`; `rim0..3` use `#FFF87E5E` (arcs/icons), `#FFFFFFFF` (text/dot), `#FF4B261B` (track) | `UNAMBIGUOUS_FIX` | `HIGH` | Sampled/drifted hexes instead of exact stock `#F0795A` / `#FEFAF3` |
| `WRONG_GEOMETRY` | `wx` (`complication-0`) x-position | `#complication-0 { x: 50%; y: 50%+20; w: 118 (110.6px); anchor: top-middle }` → `x=169.7, y=161.25` (`main.css:35`) | `x="174" y="156" width="111" height="28"` (center `229.5` — shifted 4.5px right!) | `UNAMBIGUOUS_FIX` | `HIGH` | Visually off-center relative to date & digital time above it |
| `WRONG_GEOMETRY` | Digital time 12h/24h hour padding | 12h `%I:%M:%S %p` / `%I:%M %p`; 24h `%T` / `%R` — zero-padded hours (`main.css:95-103`) | Uses `[HOUR_1_12]` and `[HOUR_0_23]` (unpadded) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Should use `[HOUR_1_12_Z]` and `[HOUR_0_23_Z]` |
| `WRONG_AMBIENT` | `rim0..3` AOD arc width & rating dot scale | `anim-lopower.anim-arc-width { to: 8 (7.5px) }`, `anim-indicator-scale { to: 0.5 }`, lighter AOD font `500_R55` (`main.css:50-53,62`) | No AOD variant on arc strokes or indicator dots (stay 15px / 1.0×); text just dims `alpha=220` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Expressible with AOD `<Variant>` / AOD group |
| `WRONG_WIDGET_INTERNAL` | `rim0..3` icon size & `[COMPLICATION.TITLE]` | `image-container { 24×24 → 22.5×22.5 }` (`complication.css:320`); renders `#title` + `50%` `#comp-text` when both present (`main.css:92`) | Icons are `18×18` (4.5px too small); `[COMPLICATION.TITLE]` never rendered | `UNAMBIGUOUS_FIX` | `MEDIUM` | — |
| `WRONG_WIDGET_INTERNAL` | `rim0..3` `WEIGHTED_ELEMENTS` | Renders colored weighted segments (`complication.css:65-67`, `complication.defs:746-773`) | Renders only a static `#FF4B261B` track arc (no `<WeightedStroke>`) | `UNAMBIGUOUS_FIX` | `MEDIUM` | WFF v4 supports `<WeightedStroke colors=... weights=...>` |
| `WRONG_WIDGET_INTERNAL` | `wx` (`complication-0`) image types | `#complication-0 #image-container { display: discard }` (`main.css:37`) — images discarded; `fixedComplicationDataSource=true` | Renders `MONOCHROMATIC_IMAGE`/`SMALL_IMAGE`/`PHOTO_IMAGE` icons & adds `LONG_TEXT` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Also stock `supportedTypes` omits `LONG_TEXT`/`SMALL_IMAGE`/`PHOTO_IMAGE` |
| `WRONG_GEOMETRY` | `SecondHand` sweep behavior | `<SweepSecondHand>` smooth sweep (`analog_clock.defs:21`) | `<SecondHand>` without `<Sweep />` (1Hz discrete tick) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Add `<Sweep />` inside `<SecondHand>` |
| `EXTRA` | `bg.png` + unused `drawable-nodpi/bf_*.png` | Plain black viewport `#000000`; no bitmap digits | `PartImage bg` (solid black `450×450`) + 11 unused `bf_*.png` files | `UNAMBIGUOUS_FIX` | `LOW` | Redundant texture / dead APK resources |
| `WRONG_COLOR` | `hour_hand.png` / `minute_hand.png` tint | `color-a = #FEFAF3` (`jpj`, `main.css:21,23`) | Baked `#FDF9F1` (1–2 channel delta; cannot recolor with ColorConfiguration) | `UNAMBIGUOUS_FIX` | `LOW` | Use white sprite + `tintColor` once ColorConfiguration is added |
| `WRONG_AMBIENT` | Dial/date/time/wx AOD dimming | Stock keeps dial, date, time, `complication-0` at opacity 1.0 in AOD (only hides seconds hand & seconds digits) (`main.view:34-47`, `analog_clock.defs:23-24`) | WFF dims outer dial (`180`), inner dial (`150`), date/time/wx (`220`) | `UNSURE_KEEP` | `LOW` | Intentional WFF burn-in/OPR dimming safeguard |
| `WRONG_GEOMETRY` | Pinion diameter | `#analog-hands-pinion r=10` (`18.75px`), `#analog-hands-hole r=5` (`9.375px`) (`main.css:27-28`) | `20px` outer / `10px` inner (1px rounding) | `UNSURE_KEEP` | `LOW` | Subpixel integer rounding |
| `CONFIG_DIFF` | Default complication providers | `0`: Weather (fixed), `1`: Cardio Load, `2`: Steps, `3`: HR, `4`: Calories (`res/8Y.xml:98-177`) | All 5 slots default to `EMPTY` | `UNSURE_KEEP` | `LOW` | **Intentional per owner rule** (WFF slots default to EMPTY) |
| `MISSING` | Fixed weather / disabled tap on `complication-0` | `fixedComplicationDataSource=true` (`res/8Y.xml:100`), `#tap-region { display: discard }` (`main.css:44`) | User-editable tappable `ComplicationSlot` | `WFF_LIMITATION` | `LOW` | Spec: `complicationSlotElement.xsd:55` has `isCustomizable="FALSE"`, but `defaultProviderPolicyElement.xsd:26-44` lacks system `WEATHER` and owner `EMPTY` default policy requires keeping slots editable; WFF has no separate non-tappable flag. |
| `MISSING` | Custom TalkBack date+time tap region | `#a11y-date-time-tap-region` (`SCAnalogWatchFaceService.java:95-123`) | Not present | `WFF_LIMITATION` | `LOW` | WFF v4 has no programmatic a11y tap regions |

---

---

### Rank 14: `abstract` (`AbstractWatchFaceService`)

#### Stock Element Inventory
- **Service / Builder:** `p000abstract/AbstractWatchFaceService.java` → `jhm.aa(this, 0, 0, fmm(14), 254)` → virtual canvas **`192 × 192`** (`scale = 2.34375`), `backgroundColor = #FF000000`, `watch_face_abstract.xml` (`res/2W.xml`).
- **Dial Elements:**
  - `TICK_STYLES` (`irh`, `ilk(7)`): 2 options:
    - `[0]` `Null` (`None`, **default**, `jaf.a`): no dial artwork.
    - `[1]` `numerals_Abstract` (`Numerals`, `jaf.f`): `drawable/tickstyle_numerals_iv` (`res/fk.png`), full-canvas `192×192`, tinted with colorway.
- **Hands (`fmm(14)`):**
  - `jar.d` (`jao(5)` → `jao(11)`): shadow `analog_hand_shadow_min_short` rect `(79, 5, 113, 46)` → `(185.2, 11.7, 79.7, 96.1)`.
  - `jar.j` (`izi(19)`): standard hour hand — shadow `(74,25,118,116)`, black inner `jar.i` (0.4 alpha), colored fill `jaq(3)` (`p=13.5`=`31.6px`, `o=65`=`152.3px`, `q=-7.5`=`-17.6px`, `r=6.0`, color `iqx.f()` = `colorA`, **fades to opacity 0 in ambient**), outline `jaq(4)` (`p=15.0`=`35.2px`, `o=65.0`=`152.3px`, `q=-7.5`=`-17.6px`, `r=7.5`, stroke `1.5`=`3.5px`, stays visible in ambient).
  - `jar.g` (`jao(8)`): **circular orbiting second hand** — orbit radius `ilu.c = 88.25` (`206.84px` from center), dot radius `ilw.o = 5.75` (**`26.95px` diameter**), color `iqx.d()` (`colorD`; for Graphite `#B0B0B0`), shadow `izi(13)` `analog_circular_shadow_sec` `(85,-4,107,18.75)`, hidden in ambient.
  - `jar.c` (`jao(4)` + `jao(13)`): **short floating pill minute hand** — `LinearElement` stroke width `6.11` (`14.32px`, cap ROUND), `q = 59.0` (`138.28px` start radius), `o = 22.57` (`52.90px` center-to-center length) → visual pill spans `y = 26.66..93.88` (**`67.22px` total length × `14.32px` width**), color `#FFFFFFFF` (`-1`).
- **Date:** None.
- **Complication Slots (`fmm(12)` → `ilk(6)`, `watch_face_abstract.xml`):**
  - `slotId = 0`, `initiallyEnabled = true`, `boundsType = ROUND_RECT (0)`, raw `(74.5, 120, 117.5, 163) / 192` → **`450px: x=174.6, y=281.25, w=100.8, h=100.8`**.
  - `supportedTypes`: `WEIGHTED_ELEMENTS|GOAL_PROGRESS|RANGED_VALUE|SHORT_TEXT|MONOCHROMATIC_IMAGE|SMALL_IMAGE`.
  - Default provider: `systemDataSourceFallback = -1` (EMPTY), type `3` (`SHORT_TEXT`).
  - Renderer: standard `ikb` bulb (`R.font.google_sans_bold`), disc/track `csi.d(colorA, 30)` (`#1E949494` for Graphite), progress/icon `colorA` (`#FF949494`), text/title `#FFFFFFFF`.
- **Configurations (`fmm(13)`, `watch_face_abstract.xml`):**
  - `COLORWAYS`: `all_colorway` (**51 options**), `defaultOptionIndex = 0` (`Graphite`: `#949494 / #9B9B9B / #616161 / #B0B0B0`).
  - `TICK_STYLES`: **2 options** (`None` [default=0], `Numerals`).
  - `VISIBILITY:Second`: Boolean (On/Off, default On).
  - Flavors (6): `flavor_mint` (Mint), `flavor_stream_with_numerals`, `flavor_pomelo`, `flavor_milkshake_with_numerals`, `flavor_avocado`, `flavor_arctic_with_numerals`.

#### WFF Element Inventory
- **Metadata:** `CLOCK_TYPE=ANALOG`, `PREVIEW_TIME=10:09:36`.
- **UserConfigurations:** **NONE**.
- **Scene (`#FF000000`):**
  - `ComplicationSlot slotId="0"` at `x=175 y=281 w=101 h=101`, `BoundingOval`, `EMPTY`/`SHORT_TEXT`, `supportedTypes` adds `LONG_TEXT`, `PHOTO_IMAGE`.
    - `SHORT_TEXT`: opaque `#FF2B2733` disc, `TITLE` (`y=24 h=24 size=22`), `TEXT` (`y=31 h=34 size=35` — overlaps title!), bottom `MONOCHROMATIC_IMAGE` (`x=37 y=73 w=27 h=27`, untinted), no `<Condition>`.
    - `RANGED_VALUE`: `Arc` `w=88` `thickness=7` track `#33FFFFFF`, progress `#FFFFFFFF`, `0..360°`, indicator `22/16px`, `TEXT` `y=36`.
    - `GOAL_PROGRESS`: identical to `RANGED_VALUE` and **uses `[COMPLICATION.RANGED_VALUE_VALUE]` / `MIN` / `MAX`**!
    - `WEIGHTED_ELEMENTS`: empty track `#33FFFFFF` + `TEXT`.
  - `AnalogClock (0,0,450,450)`:
    - `HourHand` `hour_hand.png` (`30×157`, solid `#FF949494`), `x=210 y=97 pivotY=0.81529` (`97+128=225`), ambient `alpha=160`.
    - `MinuteHand` `minute_hand.png` (`15×198`, white pill `bbox=(0,0,15,27)` → `27px` tall at `y=47..74`), `x=218 y=47 pivotY=0.89899`, ambient `alpha=160`.
    - `SecondHand` `second_hand.png` (`24×242`, white dot `22×23` at top), `x=213 y=6 pivotY=0.90496 tintColor=#FFB0B0B0`, ambient `alpha=0`.
- **Res Assets:** `bg.png` (black, unused), `hour_hand.png`, `minute_hand.png`, `second_hand.png`, `font/facefont.ttf`.

#### Diff Table (`abstract`)

| Category | Element | Stock (450px) | WFF | Classification | Severity | Notes |
|---|---|---|---|---|---|---|
| `WRONG_WIDGET_INTERNAL` | `GOAL_PROGRESS` arc transform | Progress `value / target` (`ikb.y()`) | Uses `[COMPLICATION.RANGED_VALUE_VALUE]` / `_MIN` / `_MAX` | `UNAMBIGUOUS_FIX` | `CRITICAL` | Broken expression; goal progress arc never updates. Must use `GOAL_PROGRESS_VALUE` / `GOAL_PROGRESS_TARGET_VALUE`. |
| `WRONG_GEOMETRY` | Minute hand pill (`jar.c`) | `14.3px` wide, `67.2px` long, `y=26.7..93.9` (`jao(4,13)`: `d=6.11, q=59, o=22.57`) | `15px` wide, **`27px` long**, `y=47..74` (`minute_hand.png` bbox `0,0,15,27`) | `UNAMBIGUOUS_FIX` | `HIGH` | Pill is <half stock length and positioned too far inward. |
| `WRONG_WIDGET_INTERNAL` | `SHORT_TEXT` layout & disc (`ikb`) | Disc `csi.d(colorA, 30)` (`#1E949494`), icon at TOP (`23.4px`, tinted `colorA`), conditional title/text/icon layout (`ikb.J()`) | Opaque `#FF2B2733` disc; `TITLE` (`y=24..48`) **overlaps** `TEXT` (`y=31..65`); untinted icon at BOTTOM (`y=73`); no `<Condition>` | `UNAMBIGUOUS_FIX` | `HIGH` | Title and text collide; wrong opaque purple-grey disc; wrong icon anchor & missing tint. |
| `CONFIG_DIFF` | `COLORWAYS` (`all_colorway`) | 51 colorways, default idx 0 `Graphite` (`#949494/#9B9B9B/#616161/#B0B0B0`) (`watch_face_abstract.xml`, `jac.a()`) | None (hardcoded Graphite) | `UNAMBIGUOUS_FIX` | `HIGH` | Add `ColorConfiguration` with stock colorways (default Graphite). |
| `WRONG_AMBIENT` | Hour hand ambient (`jar.j`) | Fill fades to `0.0` (`izt(11)`), leaving **hollow outline** (`jaq(4)`, `3.5px` stroke) | Solid `hour_hand.png` dimmed to `alpha=160` | `UNAMBIGUOUS_FIX` | `HIGH` | WFF can swap to an outline `HourHand` drawable in ambient (`Variant` alpha 0/255). |
| `CONFIG_DIFF` | `TICK_STYLES` (`jaf.a, jaf.f`) | 2 options: `None` (default), `Numerals` (`tickstyle_numerals_iv`) (`ilk(7)`) | None | `UNAMBIGUOUS_FIX` | `MEDIUM` | Expressible via `ListConfiguration` toggling `tickstyle_numerals_iv` overlay. |
| `CONFIG_DIFF` | `VISIBILITY:Second` | Boolean toggle On/Off (`izd(17)` → `jaq(14)`) | None | `UNAMBIGUOUS_FIX` | `MEDIUM` | Expressible via `BooleanConfiguration`. |
| `WRONG_COLOR` | `RANGED_VALUE` / `GOAL` arc colors | Track `csi.d(colorA, 30)` (`#1E949494`), progress `colorA` (`#FF949494`), bottom gap + icon when icon present (`ikb`) | Track `#33FFFFFF`, progress `#FFFFFFFF`, always `0..360°`, no icon, always shows rating dot even for non-rating | `UNAMBIGUOUS_FIX` | `MEDIUM` | Missing colorway tint, missing icon & bottom gap, rating dot shown unconditionally. |
| `WRONG_GEOMETRY` | Second hand dot (`jar.g`) | Diameter `26.95px` (`jao(18)`: `o=5.75`, radius×2×2.34375), orbit `206.8px` | Diameter `22px` (`second_hand.png` bbox `1,1,23,24`), orbit `207px` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Dot is `~5px` too small; orbit radius matches (`207px`). |
| `WRONG_GEOMETRY` | Hour hand width (`jar.j`) | `35.2px` wide × `152.3px` long (`p=15, o=65, q=-7.5`) | `30px` wide × `157px` long (`hour_hand.png` inner `28×155`) | `UNAMBIGUOUS_FIX` | `MEDIUM` | ~5px too narrow vs stock `15.0 * 2.34375`. |
| `EXTRA` | `ComplicationSlot` supportedTypes | `WEIGHTED_ELEMENTS\|GOAL_PROGRESS\|RANGED_VALUE\|SHORT_TEXT\|MONOCHROMATIC_IMAGE\|SMALL_IMAGE` | Adds `LONG_TEXT`, `PHOTO_IMAGE` | `UNSURE_KEEP` | `LOW` | Extra types harmless in picker, though not in stock `bulb_supported_types`. (Default `EMPTY` matches stock `-1` and owner rule.) |
| `MISSING` | Hand drop shadows (`jar.d/j/g`) | `analog_hand_shadow_hour`, `analog_hand_shadow_min_short`, `analog_circular_shadow_sec` | Omitted | `UNSURE_KEEP` | `LOW` | Subtle shadows; can be baked into hand PNGs if desired. |

---

---

### Rank 15: `analog` (`AnalogClassicWatchFaceService`)

#### Stock Element Inventory
- **Service / Builder:** `analogclassic/AnalogClassicWatchFaceService.java` → `jhm.aa(this, 0, 0, ixk(6), 254)` → virtual canvas **`192 × 192`** (`scale = 2.34375`), `backgroundColor = #FF000000`, `watch_face_analogclassic.xml` (`res/er.xml`).
- **Dial Elements (`ixk(8)` → `ixq(2)`):**
  - `TICK_STYLES` (**5 options**):
    - `[0]` `Null` (`None`, **default**, `jaf.a`)
    - `[1]` `numeralsI_Analog` (`Numerals I`, `jaf.b`, `tickstyle_numerals_i`)
    - `[2]` `numeralsII_Analog` (`Numerals II`, `jaf.c`, `tickstyle_numerals_ii`)
    - `[3]` `dashes_Analog` (`Dashes`, `jaf.d`, `tickstyle_dashes_i`)
    - `[4]` `dots_Analog` (`Dots I`, `jaf.e`, `tickstyle_dots_i`)
- **Hands (`ixk(6)`):**
  - `jar.b` (minute shadow `(79,-1,113,99)`), `jar.f` (second shadow `(83,2,109,101)`).
  - `jar.j` (standard hour hand): `35.2px` wide × `152.3px` long (`p=15, o=65, q=-7.5`), fill `iqx.f()` (`#A2C2F7` in Ocean), **hollow outline in ambient**.
  - `jar.a` (standard minute hand): `8.2px` wide × `212.1px` long (`d=3.5, o=87, q=-2.0`, cap ROUND), `#FFFFFFFF`.
  - `jar.e` (standard second hand): `2.34px` wide × `208.6px` long (`r=1.0, o=88, q=-0.5`, cap ROUND) + **solid** center dot `9.4px` dia (`o=2.0`), hidden in ambient.
- **Complication Slots (`ixk(7)` → `ixq(0)`, `watch_face_analogclassic.xml`):**
  - `slotId = 0`, `initiallyEnabled = true`, `(74.5, 120, 117.5, 163)/192` → **`(174.6, 281.25, 100.8×100.8)`**.
  - `supportedTypes`: `bulb_supported_types` (6 types). Default: Fitbit HR (`fallback=7(3)`).
  - Renderer: standard `ikb` bulb (`google_sans_bold`), disc/track `csi.d(colorA, 30)` (`#1EA2C2F7` in Ocean), progress/icon `colorA` (`#FFA2C2F7`), text/title `#FFFFFFFF`.
- **Configurations (`watch_face_analogclassic.xml`):**
  - `COLORWAYS`: `all_colorway` (**51 options**), `defaultOptionIndex = 28` (**Ocean**: `#A2C2F7 / #94BAFA / #2E5FB0 / #C0D8FF`).
  - `TICK_STYLES`: **5 options** (default `None`).
  - `VISIBILITY:Second`: Boolean (On/Off).
  - Flavors (5): `flavor_ocean_none`, `flavor_mint_numerals_1`, `flavor_champagne_numerals_2`, `flavor_limoncello_dashes`, `flavor_keylime_dot_1`.

#### WFF Element Inventory
- **Metadata:** `CLOCK_TYPE=ANALOG`, `PREVIEW_TIME=10:09:36`.
- **UserConfigurations:** `ColorConfiguration id="themeColor" defaultValue="blue"` (**4 options**: `blue=#A2C2F7 #A2C2F7 #2E5FB0`, `sage=#CCE4DF #CCE4DF #9ECEC4`, `pink=#FABBFF #FABBFF #E040FB`, `amber=#FFD54F #FFD54F #F9AB78`).
- **Scene (`#FF000000`):**
  - `ComplicationSlot slotId="0"` at `x=175 y=281 w=101 h=101`, `BoundingOval`, `EMPTY`/`SHORT_TEXT`, 8 types (adds `LONG_TEXT`, `PHOTO_IMAGE`).
    - `SHORT_TEXT`: opaque `#FF2B2733` disc, `TEXT` only (`y=16 h=52 size=30`, **no `TITLE`**!), untinted icon at bottom (`x=36 y=59 w=28 h=28`).
    - `RANGED_VALUE`: track `#33FFFFFF`, progress `#FFFFFFFF`, `0..360°`, always shows rating dot, no icon.
    - `GOAL_PROGRESS`: **uses `[COMPLICATION.RANGED_VALUE_VALUE]` / `MIN` / `MAX`**!
  - `AnalogClock (0,0,450,450)`:
    - `HourHand` `39×152` `x=206 y=90 pivotY=0.88816 tintColor=themeColor.1`, ambient `alpha=160`.
    - `MinuteHand` `12×218` `x=219 y=27 pivotY=0.90826`, ambient `alpha=160`.
    - `SecondHand` `5×238` `x=223 y=22 pivotY=0.85294 tintColor=themeColor.2`, ambient `alpha=0`.
  - Center dot `PartDraw 12×12` at `(219,219)` with `6×6` `#FF000000` center hole.
- **Res Assets:** `dial.png` & `dial_base.png` (both `450×450` empty transparent PNGs, unused), `bg.png` (unused), `hour_hand.png`, `minute_hand.png`, `second_hand.png`, `facefont.ttf`.

#### Diff Table (`analog`)

| Category | Element | Stock (450px) | WFF | Classification | Severity | Notes |
|---|---|---|---|---|---|---|
| `WRONG_WIDGET_INTERNAL` | `GOAL_PROGRESS` arc transform | Progress `value / target` (`ikb.y()`) | Uses `[COMPLICATION.RANGED_VALUE_VALUE]` / `_MIN` / `_MAX` | `UNAMBIGUOUS_FIX` | `CRITICAL` | Broken expression; goal progress never updates. |
| `WRONG_WIDGET_INTERNAL` | `SHORT_TEXT` missing title, wrong disc & icon (`ikb`) | Disc `csi.d(colorA, 30)` (`#1EA2C2F7`), icon at TOP (`23.4px`, tinted `colorA`), `TITLE` above `TEXT`, conditional layout | Opaque `#FF2B2733` disc, **`[COMPLICATION.TITLE]` completely missing**, untinted icon at bottom (`y=59`) | `UNAMBIGUOUS_FIX` | `HIGH` | Title omitted; wrong opaque disc; icon inverted & untinted. |
| `CONFIG_DIFF` | `TICK_STYLES` (`ixq(2)`) | 5 options: `None` (default), `Numerals I`, `Numerals II`, `Dashes`, `Dots I` (`jaf.a..e`) | None (`dial.png` / `dial_base.png` are blank unused PNGs) | `UNAMBIGUOUS_FIX` | `HIGH` | Expressible via `ListConfiguration` with stock tick PNGs. |
| `WRONG_AMBIENT` | Hour hand ambient (`jar.j`) | Fill opacity `0.0` (`izt(11)`), hollow `3.5px` outline (`jaq(4)`) | Solid `hour_hand.png` dimmed to `alpha=160` | `UNAMBIGUOUS_FIX` | `HIGH` | Swap to outline hand in ambient. |
| `CONFIG_DIFF` | `COLORWAYS` (`all_colorway`) | 51 options (`defaultIdx=28` `Ocean`: `#A2C2F7/#94BAFA/#2E5FB0/#C0D8FF`) | 4 options only (`blue` matches Ocean `#A2C2F7`/`#2E5FB0`, `pink` has `#E040FB` vs `#DD56E9`, `amber` is `#FFD54F` vs `#FFD88A`) | `UNAMBIGUOUS_FIX` | `HIGH` | Missing 47 colorways; inaccurate hex on `pink`/`amber`. |
| `CONFIG_DIFF` | `VISIBILITY:Second` | Boolean toggle On/Off (`izd(17)`) | None | `UNAMBIGUOUS_FIX` | `MEDIUM` | Expressible via `BooleanConfiguration`. |
| `WRONG_GEOMETRY` | Minute hand (`jar.a`) | `8.2px` wide × `212.1px` long, tail `8.8px` (`d=3.5, o=87, q=-2.0`) | `12px` wide (+46%) × `218px` long, tail `20px` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Noticeably too thick and oversized tail. |
| `WRONG_GEOMETRY` | Second hand & center dot (`jar.e`) | `2.34px` wide, tail `2.3px` (`r=1.0, o=88, q=-0.5`); solid `9.4px` center dot (no hole) | `5px` wide (+114%), tail `35px`; `12px` dot with `6px` black center hole | `UNAMBIGUOUS_FIX` | `MEDIUM` | Too thick, long tail not in stock, extra black center hole. |
| `WRONG_COLOR` | `RANGED_VALUE` / `GOAL` arc styling (`ikb`) | Track `csi.d(colorA, 30)`, progress `colorA`, bottom gap + icon when icon present | Hardcoded `#33FFFFFF`/`#FFFFFFFF`, no icon/gap, unconditional rating dot | `UNAMBIGUOUS_FIX` | `MEDIUM` | Use `[CONFIGURATION.themeColor.0]` and conditional rating dot/icon gap. |
| `WRONG_GEOMETRY` | Hour hand width (`jar.j`) | `35.2px` wide × `152.3px` long (`p=15, o=65, q=-7.5`) | `39px` wide × `152px` long | `UNAMBIGUOUS_FIX` | `MEDIUM` | Slightly too wide (`+3.8px`). |
| `EXTRA` | Unused empty PNGs (`dial.png`, `dial_base.png`, `bg.png`) | None | 3 unused `450×450` PNGs in `res/drawable/` | `UNAMBIGUOUS_FIX` | `LOW` | Dead assets. |
| `EXTRA` | `supportedTypes` (`LONG_TEXT`, `PHOTO_IMAGE`) | `bulb_supported_types` (6 types) | 8 types | `UNSURE_KEEP` | `LOW` | Extra types not in stock. (Default `EMPTY` matches owner rule.) |
| `MISSING` | Hand drop shadows (`jar.b/f/j`) | Stock shadow bitmaps | Omitted | `UNSURE_KEEP` | `LOW` | Subtle visual detail. |

---

---

### Rank 16: `shapes` (`ShapesWatchFaceService`)

#### 6.1 Stock Element Inventory
- **Canvas**: `192 × 192` (`jhm.aa(this, 0, 0, new jrp(this, 7), 254)` → `scale = 2.34375`). Background `#FF000000`.
- **Dial Elements (`jse:9`, `jsf:6`, `jsg`, `jsi`)**:
  - `googleshapes` Lottie (`R.raw.lottiedata_googleshapes`, `192×192`), 12 distinct geometric hour markers (`1..12`), each colored independently via `jsi.m(1..12)` for both `Fill 1` and `Stroke 1`, PLUS `"12 Outline"` (`Ellipse 1` `Stroke 1`) in `jsi.m(12)`.
  - Default colorway `jsg.a` (`Google Red` / `Default`):
    - Hands: Hour `#EA4335`, Minute `#FFFFFF`, Second `#FAD2CF`.
    - 12 Shapes (`1..12`): 1=`#1E8E3E`, 2=`#FDD663`, 3=`#D93025`, 4=`#8AB4F8`, 5=`#9334E6`, 6=`#FFFFFF`, 7=`#81C995`, 8=`#F9AB00`, 9=`#F28B82`, 10=`#1A73E8`, 11=`#C58AF9`, 12=`#C4C4C4`.
  - 2 layouts (`jse:12,13,16`, `jsf:7,8`): `Hours` (all 12 shapes) and `Cardinal` (only 12, 3, 6, 9 shapes).
- **Clock / Hands (`jrp:7`, `jar.j/a/e`)**:
  - **Hour (`jar.j`)**: Solid `w=31.6px, len=152.3px, tail=17.6px` in `colorHour` (`#EA4335`), switching to **hollow outline (`w=35.2px, stroke=3.5px`)** in ambient.
  - **Minute (`jar.a`)**: `w=8.2px, len=203.9px, tail=4.7px`, `colorMinute` (`#FFFFFF`).
  - **Second (`jar.e`)**: `w=2.3px, len=206.3px, tail=1.2px`, `colorSecond` (`#FAD2CF`), center dot `diam 9.4px`, both hidden in ambient.
- **Complication Slot (`jrp:8`, `jse:14`)**:
  - **1 standard bulb slot**: Slot `0` (`rwf_id_shapes_bottom_center_bulb_complication`, font `google_sans_bold`, `ikb` style — disc/track `alpha=30` of `colorPrimary` `#EA4335`, progress arc in `colorPrimary`).
- **Configurations (`jse:11,15,16`, `jsg`)**:
  - `COLORWAYS`: **7 options** (`jsg.a..g`: `Default` [Google Red], `A06`, `A09`, `A13`, `A18`, `A04`, `A21`).
  - `COMPLICATIONS_LAYOUT_STYLES`: **2 options** (`Hours`, `Cardinal`).

#### 6.2 WFF Element Inventory (`watch-faces/shapes/src/main/res/raw/watchface.xml`)
- **Metadata**: `CLOCK_TYPE=ANALOG`, `PREVIEW_TIME=10:09:36`.
- **UserConfigurations**: **NONE** (`Google Red` + `Hours` hardcoded).
- **Scene (`#FF000000`)**:
  - `shapeMarkers` group (ambient `alpha=150`): 12 geometric markers at hours 1..12 with exact `jsg.a` hex colors (`12`=26px grey circle, `1`=green pill, `2`=yellow circle, `3`=red rounded square, `4`=light-blue triangle, `5`=purple pentagon, `6`=white "G" arc+bar, `7`=light-green pill, `8`=orange circle, `9`=pink diamond, `10`=blue triangle, `11`=lavender pentagon).
  - 1 `<ComplicationSlot slotId=0 x=173 y=281 w=101 h=101>` (`BoundingOval`, `EMPTY` default, 8 types):
    - `SHORT_TEXT`: `#FF2B2733` disc; `TITLE` (`y=24, h=24, size=22`) + `TEXT` (`y=31, h=34, size=35`) + `ICON` (`y=73, 27×27`) all drawn unconditionally — **TITLE and TEXT overlap** (`24..48` vs `31..65`)!
    - `RANGED_VALUE`: `88×88` ring `thickness=7`, `#33FFFFFF`/`#FFFFFFFF`, indicator dot black outer + white inner.
    - `GOAL_PROGRESS`: **uses `[COMPLICATION.RANGED_VALUE_VALUE/MIN/MAX]`** instead of `GOAL_PROGRESS_*`!
  - `<AnalogClock>`: `HourHand` (`39×152`, baked `#EA4335`, `y=90`, ambient `alpha=160`), `MinuteHand` (`12×219`, `y=26`, ambient `alpha=160`), `SecondHand` (`5×240`, `y=20`, `tintColor=#FFFAD2CF`, ambient `alpha=0`).
  - Center dot `x=221 y=221 w=9 h=9` `#FFFAD2CF`, **no ambient variant**.

#### 6.3 Diff Table (`shapes`)

| Category | Element | Stock (450px) | WFF | Classification | Severity | Notes |
|---|---|---|---|---|---|---|
| `WRONG_WIDGET_INTERNAL` | `GOAL_PROGRESS` expression (Slot 0) | Uses goal progress value / target value (`ikb`) | Uses `[COMPLICATION.RANGED_VALUE_VALUE/MIN/MAX]` (`watchface.xml:129,132`) | `UNAMBIGUOUS_FIX` | `CRITICAL` | Replace with `[COMPLICATION.GOAL_PROGRESS_VALUE] / clamp([COMPLICATION.GOAL_PROGRESS_TARGET_VALUE], 1, 1000000)`. |
| `WRONG_WIDGET_INTERNAL` | `SHORT_TEXT` title/text overlap (Slot 0) | `ikb` switches layouts dynamically based on icon/title presence | Unconditional `TITLE` (`y=24..48`) overlaps `TEXT` (`y=31..65`) (`watchface.xml:54-65`) | `UNAMBIGUOUS_FIX` | `HIGH` | Add 4-branch `<Condition>` (`ICON+TITLE`, `TITLE`, `ICON`, `TEXT`-only) like `pacific`/`time_in_time`. |
| `CONFIG_DIFF` | `ColorConfiguration` (`COLORWAYS`) | **7 colorways** (`jsg.a..g`: Default Google Red, A06, A09, A13, A18, A04, A21) (`jse:15`) | `UserConfigurations: NONE` (Default hardcoded) | `UNAMBIGUOUS_FIX` | `HIGH` | Add `ColorConfiguration` with all 7 stock palettes (note: 12 distinct colors in `Default` can use a `ListConfiguration` or `ColorConfiguration` + per-palette groups). |
| `CONFIG_DIFF` | Layout styles (`COMPLICATIONS_LAYOUT_STYLES`) | **2 layouts**: `Hours` (all 12 shapes) & `Cardinal` (12, 3, 6, 9 only) (`jse:12,13,16`) | Missing (`Hours` hardcoded) | `UNAMBIGUOUS_FIX` | `HIGH` | Add `ListConfiguration` hiding non-cardinal shapes (`1,2,4,5,7,8,10,11`) in `Cardinal` mode. |
| `WRONG_AMBIENT` | Center dot (`x=221 y=221`) | `jar.e` (`jaq:0`) hides center dot with second hand in ambient | No `<Variant mode="AMBIENT" target="alpha" value="0"/>` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Add ambient `alpha="0"` to center dot. |
| `WRONG_AMBIENT` | Hour hand ambient style | `jar.j` switches to hollow outline (`stroke 3.5px`) in ambient | Solid baked `#EA4335` PNG dimmed to `alpha=160` | `UNAMBIGUOUS_FIX` | `HIGH` | Swap to hollow outline hour-hand in ambient. |
| `WRONG_WIDGET_INTERNAL` | Complication disc, track & arc color | `ikb.X(iqx)` = `alpha=30` of `colorPrimary` (`#EA4335`), progress arc = `colorPrimary` (`#EA4335`); opaque `#000000` backing | Disc hardcoded `#FF2B2733`; arc track `#33FFFFFF`, progress `#FFFFFFFF`, no black backing disc on `LONG_TEXT`/`RANGED_VALUE`/`GOAL_PROGRESS` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Use themed `alpha=30` disc/track, `colorPrimary` arc, and black backing disc under arc types. |
| `WRONG_GEOMETRY` | Slot 0 horizontal centering | Bottom-center (`centerX = 225`) | `x=173, width=101` → `centerX = 223.5` (1.5px left) | `UNAMBIGUOUS_FIX` | `LOW` | Change `x="173"` → `x="174.5"` (or `width=102, x=174`). |
| `WRONG_GEOMETRY` | Hand widths & tails | `jar.j`: `w=31.6px`; `jar.a`: `w=8.2px, tail=4.7px`; `jar.e`: `w=2.3px, tail=1.2px` | Hour `39px`, Minute `12px` (tail `20px`), Second `5px` (tail `35px`) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Trim hand PNGs to stock `jar.j/a/e` widths and tails. |
| `MISSING` | `12 Outline` ambient/ring detail | `jsf:2417` styles `"12 Outline"` (`Ellipse 1` `Stroke 1`) in `m(12)` (`#C4C4C4`) | Solid `26×26` ellipse only, no outline ring in ambient | `UNAMBIGUOUS_FIX` | `LOW` | Add ambient stroke-only variant for 12 marker (and shapes). |
| `WRONG_WIDGET_INTERNAL` | `PHOTO_IMAGE` missing ambient dim | Stock dims images in ambient | No `<Variant mode="AMBIENT">` on `PHOTO_IMAGE` (`watchface.xml:100`) | `UNSURE_KEEP` | `LOW` | Add `<Variant mode="AMBIENT" target="alpha" value="170"/>` for consistency. |
| `WFF_LIMITATION` | Lottie animation on shapes | `R.raw.lottiedata_googleshapes` animates shapes on wake/hour | Static shapes in WFF | `WFF_LIMITATION` | `LOW` | WFF v4 has no Lottie playback. |
| `WFF_LIMITATION` | 12 independent colors inside single `ColorConfiguration` | `jsh` defines 16 colors per colorway (`Default` has 12 unique rainbow colors) | WFF `ColorOption` supports multiple hexes, or needs `ListConfiguration` if >12 colors | `WFF_LIMITATION` | `LOW` | **N28**: 7-option `ColorConfiguration` added for hands/slot; Spec `primitiveListTypes.xsd:109-121` (`userStyleColorOptionType`) caps `ColorOption/@colors` at `maxLength="5"`, and `sceneElement.xsd:33-48` forbids scene-level `<ColorConfiguration>`, so 12 independent per-marker colors cannot live in one `ColorConfiguration`. |

---

---

### Rank 17: `analog_bold` (`AnalogBoldWatchFaceService`)

#### Stock Element Inventory
- **Service / Builder:** `analogbold/AnalogBoldWatchFaceService.java` → `jhm.aa(this, 0, 0, iwy(20), 254)` → virtual canvas **`192 × 192`** (`scale = 2.34375`), `backgroundColor = #FF000000`, `watch_face_analogbold.xml` (`res/Wk.xml`).
- **Dial Elements (`iwy(20)`, `ixk(0..3)`, `ixm`, `AnalogBoldTextElement`):**
  - Tick overlays (`ixk(0,1)`, `ixm.a`): `TICK_STYLE` (3 options): `[0]` `No Dashes` (**default**), `[1]` `Dashes & Dots` (`indices_markers_minute_dots` + `indices_markers_hour_dashes`), `[2]` `Dashes` (`indices_markers_hour_dashes`). Bounds `(-5.5,-5.5,197.5,197.5)` (shrunk to `(12,12,180,180)` in `Info_IV`). Tinted `iqx.f()` (`colorA`).
  - Numerals (`AnalogBoldTextElement`, `ixm.b()`): cardinal numerals `12`, `3`, `6`, `9` (`3` hidden in `Date` default layout `ixo.b`; `6` hidden in `Info_I`; `3,9` hidden in `Info_II`). Elliptical radii `rx = 57.0` (`133.6px`), `ry = 48.0` (`112.5px`), text size `70.0` (**`164.1px`**).
    - Font (`iwy(20)`): `google_sans_flex.ttf` with `TYPEFACE` (2 options):
      - `Standard`: `wght=676, wdth=80, ROND=0`, letterSpacing `0px`.
      - `Rounded` (**default idx 1**): `wght=1000, wdth=80, ROND=100`, letterSpacing `-1px`.
    - Color (`ive(8)`): `iqx.f()` (`#FABBFF` in Flamingo) at **`opacity = 0.65f`**.
    - **Ambient (`ive(10)`, `iwy(18,19)`):** interactive filled numerals fade to `0.0`, while a second `AnalogBoldTextElement` with `Paint.Style.STROKE` (`strokeWidth = 4.0`) fades IN to `opacity = 0.65f` (**hollow outlined numerals in ambient!**).
- **Date (`ixk(2,3)`, `ixm.b`, `StandardDateElement`):**
  - Enabled in `Date` default layout (`ixo.b`). Bounds `ixm.b = (139.93, 85.2, 174.37, 107.72)/192` → **`(328.0, 199.7, 80.7×52.8)`**, corner radius `4.0` (`9.4px`), text size `17.22` (`40.4px`), `dd` zero-padded day of month.
  - Interactive (`ive(7)`): box outline `iqx.f()` (`#FABBFF`), date digits `Paint.Style.FILL` color `iqx.d()` (`#FCD1FF` in Flamingo).
  - Ambient (`ive(9)`): swaps to `date-digits ambient` where date digits use `Paint.Style.STROKE` (`strokeWidth=2.0`)!
- **Hands (`iwy(20)`):** Standard `jar.b`, `jar.f`, `jar.j` (hollow in ambient), `jar.a`, `jar.e` (solid `9.4px` center dot).
- **Complication Slots (`watch_face_analogbold.xml`, 7 slots across 5 layouts):**
  - Layout `[0]` `Numerals`: 0 slots (`12,3,6,9`).
  - Layout `[1]` `Date` (**default idx 1**): **0 slots** (`12,6,9` + Date box at 3).
  - Layout `[2]` `Info I`: 1 bottom bulb (slot `0`: `(71, 120.5, 121, 170.5)/192` → `(166.4, 282.4, 117.2×117.2)`).
  - Layout `[3]` `Info II`: 2 bulbs (slot `1`: `(16,71,66,121)` → `(37.5,166.4,117.2×117.2)`, slot `2`: `(126,71,176,121)` → `(295.3,166.4,117.2×117.2)`).
  - Layout `[4]` `Info IV`: 4 corner arcs (slots `3..6`).
- **Configurations (`watch_face_analogbold.xml`):**
  - `COLORWAYS`: `four_colorway` (**35 options**), `defaultOptionIndex = 33` (**Flamingo**: `#FABBFF / #F9B0FF / #DD56E9 / #FCD1FF`).
  - `TICK_STYLE`: **3 options** (`No Dashes` [default=0], `Dashes & Dots`, `Dashes`).
  - `TYPEFACE`: **2 options** (`Standard`, `Rounded` [default=1]).
  - `COMPLICATIONS_LAYOUT_STYLES`: **5 options** (default=1 `Date`).

#### WFF Element Inventory
- **Metadata:** `CLOCK_TYPE=ANALOG`, `PREVIEW_TIME=10:09:36`.
- **UserConfigurations:** `ColorConfiguration id="themeColor" defaultValue="pink"` (**4 options**: `pink=#A279A5 #FABBFF #E040FB`, `blue`, `sage`, `amber`).
- **Scene (`#FF000000`):**
  - `bg.png` (black, ambient `alpha=150`).
  - `PartText` numerals `12` `(115,15,220×194)`, `9` `(21,128,140×194)`, `6` `(155,241,140×194)`, `facefont` `size=172` `weight=BLACK`, color `themeColor.0` (`#FFA279A5`), ambient `alpha=220`.
  - Date box `PartDraw (328,200,81×53)` `RoundRectangle` `r=12` `stroke=4` `themeColor.1` + `PartText (328,200,81×53)` `[DAY_Z]` `size=40` `BOLD` `themeColor.1` (drawn AFTER `AnalogClock` so date text sits above hands!).
  - **`<AnalogClock x="40" y="40" width="370" height="370">`**:
    - `HourHand` `36×155` `x=207 y=85 pivotY=0.90323 tintColor=themeColor.1` → **absolute pivot `(40+207+18, 40+85+140) = (265, 265)`!!**
    - `MinuteHand` `7×218` `x=222 y=27 pivotY=0.90826` → **absolute pivot `(265.5, 265)`!!**
    - `SecondHand` `2×241` `x=224 y=19 pivotY=0.85477 tintColor=themeColor.2` → **absolute pivot `(265, 265)`!!**
  - Center dot `PartDraw 12×12` at `(219,219)` (center `(225,225)` — detached from the shifted hands!).
  - **ComplicationSlots:** 0 (matches default `Date` layout, misses `Info I/II/IV`).
- **Res Assets:** `dial.png` & `dial_base.png` (unused rendered art), `hour_hand.png`, `minute_hand.png`, `second_hand.png`, `facefont.ttf`.

#### Diff Table (`analog_bold`)

| Category | Element | Stock (450px) | WFF | Classification | Severity | Notes |
|---|---|---|---|---|---|---|
| `WRONG_GEOMETRY` | `<AnalogClock>` origin offset! | Centered at `(225, 225)` (`0, 0, 450, 450`) | `<AnalogClock x="40" y="40" width="370" height="370">` with child hands at `x=207/222/224, y=85/27/19` → **pivots at `(265, 265)` (+40px right, +40px down off-center!)** | `UNAMBIGUOUS_FIX` | `CRITICAL` | Change `<AnalogClock x="0" y="0" width="450" height="450">` (or subtract 40 from child `x`/`y`). Hands are currently detached from center dot `(225,225)`. |
| `WRONG_AMBIENT` | Numerals ambient (`ive(10)`, `iwy(18,19)`) | Interactive fill fades to `0`; **hollow stroked numerals** (`Paint.Style.STROKE`, `strokeWidth=4`) fade in to `0.65` | Solid filled numerals dimmed to `alpha=220` | `UNAMBIGUOUS_FIX` | `HIGH` | Use `<Outline>` / stroke font or ambient PNG in `AMBIENT` mode and hide solid fill. |
| `WRONG_AMBIENT` | Hour hand & date ambient (`jar.j`, `ive(9)`) | Hour hand fill fades to `0` (hollow outline); date digits switch to `Paint.Style.STROKE` | Solid hour hand `alpha=160`; solid date text `alpha=220` | `UNAMBIGUOUS_FIX` | `HIGH` | Swap to outline hour hand in ambient. |
| `CONFIG_DIFF` | `COLORWAYS` (`four_colorway`) | 35 options, default `Flamingo` (`#FABBFF / #F9B0FF / #DD56E9 / #FCD1FF`) | 4 options (`pink` uses `#E040FB` instead of `#DD56E9`, date uses `#FABBFF` instead of `#FCD1FF`, `amber` wrong) | `UNAMBIGUOUS_FIX` | `HIGH` | Expand to 35 `four_colorway` options with exact hexes. |
| `CONFIG_DIFF` | Complication layouts `Info I/II/IV` (`watch_face_analogbold.xml`) | 5 layouts: `Numerals` (0), `Date` (0, **default**), `Info I` (1 bulb), `Info II` (2 bulbs), `Info IV` (4 arcs) | Only `Date` (0 slots) | `WFF_LIMITATION` | `HIGH` | Default `Date` layout legitimately has 0 slots in stock; switching between 0/1/2/4 slots conditionally is a WFF v4 limitation. (Note: `Numerals` layout with 0 slots + `3` numeral IS expressible via `ListConfiguration`!) |
| `CONFIG_DIFF` | `TICK_STYLE` (`ixm.e`, `ixk(0,1)`) | 3 options: `No Dashes` (default), `Dashes & Dots`, `Dashes` (`indices_markers_hour_dashes`, `indices_markers_minute_dots`) | None | `UNAMBIGUOUS_FIX` | `MEDIUM` | Expressible via `ListConfiguration`. |
| `CONFIG_DIFF` | `TYPEFACE` (`ixm.d`, `iwy(20)`) | 2 options: `Standard` (`wght=676, ROND=0`), `Rounded` (`wght=1000, ROND=100`, default) | None (fixed single `facefont`) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Expressible via `ListConfiguration` with two bundled font instances. |
| `WRONG_GEOMETRY` | Numeral font size (`ixm.b()`) | `70.0 * 2.34375 = 164.1px` | `172px` (`+8px`) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Slightly oversized vs stock `164px`. |
| `WRONG_GEOMETRY` | Date Z-order & corner radius (`iwy(20)`, `StandardDateElement`) | Date drawn BEFORE hands (`StandardDateElement` under `AnalogClock`? Wait: in `iwy(20)` `hru.n` is added AFTER hands, so date IS above hands! Corner radius `4.0 * 2.34375 = 9.4px`) | Corner radius `12px` (vs `9.4px`) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Change `cornerRadiusX/Y` from `12` to `9` (date above hands actually matches `iwy(20)` call order!). |
| `WRONG_GEOMETRY` | Second hand tail & center dot (`jar.e`) | Tail `2.3px`, center dot `9.4px` | Tail `35px`, center dot `12px` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Trim second hand tail and size center dot to `9–10px`. |
| `WFF_LIMITATION` | Variable font `ROND`/`wght` smooth interpolation | `google_sans_flex.ttf` variable axes | Requires static font instances in WFF | `WFF_LIMITATION` | `LOW` | Two static TTFs cover Standard + Rounded. |
| `EXTRA` | Unused `dial.png` and `dial_base.png` | None | `450×450` PNGs in `res/drawable/` never referenced in XML | `UNSURE_KEEP` | `LOW` | Dead assets can be cleaned up. |

---

---

### Rank 18: `field` (`BBBWatchFaceService`)

#### Stock Element Inventory
- **Service / Builder:** `bbb/BBBWatchFaceService.java` → `jhm.aa(this, 228, 228, izd(11), 242)` → virtual canvas **`228 × 228`** (`scale = 450 / 228 = 1.973684`), `backgroundColor = #FF000000`, `watch_face_bbb.xml` (`res/_6.xml`, `res/JM.xml`).
- **Dial Elements (`izd(11)`, `ixk(18..20)`, `izd(0..5)`, `ive(13..16)`):**
  - `Simple` layout (**default idx 0**, `ive(15)`):
    - `simple-indices-id`: `bbb_simple_indices` (3/6/9 numerals + 8 hour ticks, tinted `iqx.l()` = `#D1ABE3` in Azalea) + `bbb_simple_indices_top_marker` (12 o'clock triangle, tinted `iqx.d()` = `#FF79FA` in Azalea).
    - Ambient: swaps to `bbb_simple_indices_aod` + `bbb_simple_indices_top_marker_aod`!
  - `Bulbs` / `Arcs` layouts also use `bbb_outer_indices`, `BBBNumeralDrawable` (`00,05..55` around perimeter at `izj.b/c`), `bbb_bulb_indices`, `bbb_arcs_indices` + AOD variants.
- **Built-in Date (`ixk(10)`, `DateStampElement`, `izj.a`):**
  - **Enabled in `Simple` default layout (`ive(15)`):** `RectF(81, 150, 145, 171) / 228` → **`450px: x=159.9, y=296.1, w=126.3, h=41.4`**.
  - Renders uppercase `"EEE dd"` (e.g. `TUE 08`), font `GoogleSansFlex.ttf` (ambient: `GoogleSansFlexAod.ttf`), size `16.0 * 1.973684 = 31.6px`, with **`needsBackgroundBox = true`** (`DateStampElement` lines 39–55 draws a `20%` alpha [`alpha=51`] rounded rect corner-radius `8.0` behind ONLY the `dd` digits!).
- **Hands (`iyw`, `iyt(11..20)`, `iyv(0..5)` on `228×228`, `scale = 1.973684`):**
  - `bbb-hour-hand`: outer pill `p=10, o=68, q=0, r=4.5` → **`19.7px` wide × `134.2px` long** (NO tail!), inner stripe `p=4, o=50.7, q=14` (`7.9×100.1px`, offset `27.6px`). Ambient swaps to thin hollow outline (`p=5/3, o=51.7/49.7`).
  - `bbb-minute-hand`: outer pill `p=10, o=88, q=0, r=4.5` → **`19.7px` wide × `173.7px` long** (NO tail!), inner stripe `p=4, o=70.02, q=14` (`7.9×138.2px`). Ambient swaps to thin hollow outline (`p=5/3, o=71.02/69.02`).
  - `linear-second-hand` (`iyt(17)`): `o=101.0` (**`199.3px`**), `q=0` (NO tail!), stroke `2.0` (`3.95px`), cap ROUND, hidden in ambient.
  - Center dots (`iyt(11..14)`): `outer-center-dot` radius `11.0` (**`43.4px` dia**, `iqx.f()` = `#FFBDF8`), `inner-center-dot` radius `5.0` (**`19.7px` dia**, `iqx.d()` = `#FF79FA`). Ambient covers both with black `aod-cover-ring` (`39.5px` dia) and `aod-cover-dot` (`15.8px` dia) leaving thin rings!
- **Complication Slots (`watch_face_bbb.xml`, 8 slots across 3 layouts):**
  - `Simple` (**default idx 0**): **0 complication slots**!
  - `Bulbs` (idx 1): 4 bulbs (left `(46,89,96,139)`, right `(132,89,182,139)`, top `(89,47,139,97)`, bottom `(89,130,139,180)` / 228 → `98.7×98.7px`).
  - `Arcs` (idx 2): 4 bulbs + 4 corner arcs.
- **Configurations (`watch_face_bbb.xml`):**
  - `COLORWAYS`: `set_b_colorway` (**54 options**), `defaultOptionIndex = 14` (**Azalea**: `c0=#FFBDF8, c1=#D99CD5, c2=#D1ABE3, c3=#FF79FA`).
  - `COMPLICATIONS_LAYOUT_STYLES`: **3 options** (`Simple` [default=0], `Bulbs`, `Arcs`).
  - Flavors (6): `flavor_hibiscus_simple`, `flavor_nocturnal_arcs`, `flavor_terminus_bulbs`, `flavor_petal_arcs`, `flavor_beachball_simple`, `flavor_sonic_arcs`.

#### WFF Element Inventory
- **Metadata:** `CLOCK_TYPE=ANALOG`, `PREVIEW_TIME=10:09:36`.
- **UserConfigurations:** **NONE** (hardcoded Azalea-like colors).
- **Scene (`#FF000000`):**
  - Synthetic 8 hour ticks (`#D1ABE3`, thickness `10`, no ambient variant), top `triangle.png` (`206,13,38×29`, `#FF79FA`, no ambient variant), `PartText` `3` `(350,166,140×108)`, `6` `(155,357,140×108)`, `9` `(-41,169,140×108)` (`size=78 BOLD`, `#D1ABE3`, ambient `alpha=220`).
  - **`ComplicationSlot slotId="datewin"`** at `(140, 290, 170×50)`, `BoundingBox`, **`defaultSystemProvider="EMPTY"`**, 8 types! No built-in date element at all!
  - `AnalogClock (0,0,450,450)`:
    - `HourHand` `24×148` (`#FFBDF8`), `x=213 y=92 pivotY=0.89865` (tip `133px`, tail `15px`), ambient `alpha=160`.
    - `MinuteHand` `24×212` (`#FFBDF8`), `x=213 y=33 pivotY=0.90566` (tip `192px`, tail `20px`), ambient `alpha=160`.
    - `SecondHand` `3×230` `x=224 y=30 pivotY=0.84783 tintColor=#FFFF51FA` (tip `195px`, tail `35px`), ambient `alpha=0`.
  - Center dots `PartDraw 42×42` at `(204,204)`: outer `#FFBDF8`, inner `19×19` `#FFFF51FA` (no ambient cover rings!).

#### Diff Table (`field`)

| Category | Element | Stock (450px) | WFF | Classification | Severity | Notes |
|---|---|---|---|---|---|---|
| `MISSING` / `EXTRA` | Built-in `DateStampElement` replaced with fake `ComplicationSlot`! | `Simple` default layout has **built-in `DateStampElement`** `"EEE dd"` (`#D1ABE3` + 20% pill behind `dd`) at `(159.9, 296.1, 126.3×41.4)` and **0 complication slots** (`ixk(10)`, `ive(15)`) | **No built-in date!** Replaced with non-existent `ComplicationSlot slotId="datewin"` defaulting to `EMPTY` → blank area on default face! | `UNAMBIGUOUS_FIX` | `CRITICAL` | Replace `slotId="datewin"` with native `PartText` (`[DAY_OF_WEEK_S]`) + `PartDraw` (`20%` pill) + `PartText` (`[DAY_Z]`) at `(160, 296, 126×41)`, size `32px`. |
| `CONFIG_DIFF` | `COLORWAYS` (`set_b_colorway`) | 54 options, default idx 14 `Azalea` (`#FFBDF8 / #D99CD5 / #D1ABE3 / #FF79FA`) | None (hardcoded) | `UNAMBIGUOUS_FIX` | `HIGH` | Add `ColorConfiguration` with stock `set_b_colorway` (default Azalea). |
| `CONFIG_DIFF` | `Bulbs` (4 slots) & `Arcs` (8 slots) layouts | 3 layouts: `Simple` (0 slots, default), `Bulbs` (4 bulbs), `Arcs` (4 bulbs + 4 arcs) | Only `Simple` (plus bogus `datewin` slot) | `WFF_LIMITATION` | `HIGH` | Spec: `sceneElement.xsd:45`, `listConfigurationElement.xsd:23-39`, `complicationSlotElement.xsd:35-56` forbid conditional slot sets in WFF v4 (`ListOption/@complicationSlotIds` is WFF v5). |
| `WRONG_AMBIENT` | Hands, center rings & ticks ambient (`iyv(3..5)`, `iyt(12,14,16)`, `izd(4,5)`) | Hands switch to hollow outlined stripes; center dots gain black `aod-cover-ring` (`39.5px`) & `aod-cover-dot` (`15.8px`); indices swap to `bbb_simple_indices_aod` | Solid hands dimmed `alpha=160`; solid center dots & ticks/triangle stay `alpha=255`! | `UNAMBIGUOUS_FIX` | `HIGH` | Add ambient hollow hands, ambient black inner covers on center dots, and ambient dim/outline ticks. |
| `WRONG_GEOMETRY` | Minute hand length & tails (`iyt(20)`, `iyv(0)`) | Hour: `19.7×134.2px` (`q=0`, no tail); Minute: `19.7×173.7px` (`q=0`, no tail) | Hour: `24×148px` (tail `15px`); Minute: `24×212px` (**tip `192px` = `+18.3px` too long**, tail `20px`) | `UNAMBIGUOUS_FIX` | `HIGH` | Minute hand significantly too long and extends past pivot; both hands `+4px` wider than stock. |
| `WRONG_COLOR` | Second hand & inner center dot color (`iyu(10)`) | Azalea `d() = #FF79FA` | Hardcoded `#FFFF51FA` (more saturated magenta) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Change `#FFFF51FA` → `#FFFF79FA` (and bind to `ColorConfiguration`). |
| `WRONG_GEOMETRY` | Second hand tail & width (`iyt(17)`) | `3.95px` wide, `199.3px` tip, **`0px` tail** (`q=0`) | `3px` wide, `195px` tip, **`35px` tail** | `UNAMBIGUOUS_FIX` | `MEDIUM` | Remove counterweight tail (`pivotY=1.0`, `height=199`). |
| `WRONG_GEOMETRY` | Hour/minute inner accent stripe (`iyv(1,2)`) | Distinct inner stripe (`7.9px` wide, offset `27.6px` from center) in secondary colorway | `hour_hand.png`/`minute_hand.png` only show uniform `#FFBDF8` tint | `UNAMBIGUOUS_FIX` | `MEDIUM` | Verify/draw inner contrast stripe matching stock `bbb-hour-hand`/`bbb-minute-hand`. |
| `WRONG_GEOMETRY` | `3` / `9` numeral bounds clipping (`PartText`) | `bbb_simple_indices` bitmap sits cleanly inside `450×450` | `3` at `x=350 w=140` (`right=490`) and `9` at `x=-41 w=140` (`left=-41`) extend outside canvas | `UNAMBIGUOUS_FIX` | `MEDIUM` | Narrow width (e.g. `w=80`) or use stock `bbb_simple_indices` bitmap directly. |
| `WRONG_AMBIENT` | Top triangle & 8 ticks ambient | Swaps to `bbb_simple_indices_aod` + `top_marker_aod` | No `<Variant mode="AMBIENT">` on ticks `PartDraw` or `triangle` `PartImage` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Add ambient variant / AOD asset. |
| `WRONG_GEOMETRY` | Center dot sizes (`iyt(11,13)`) | Outer `43.4px` (`r=11×1.9737`), inner `19.7px` (`r=5×1.9737`) | Outer `42px`, inner `19px` | `UNAMBIGUOUS_FIX` | `LOW` | Within 1px (close). |
| `EXTRA` | Unused `bg.png` + `compfont.ttf` (if `datewin` removed) | None | `bg.png` unused; `compfont.ttf` only used by fake `datewin` slot | `UNAMBIGUOUS_FIX` | `LOW` | Clean up after removing fake slot. |
| `WRONG_FONT` | Synthetic `facefont` numerals vs `bbb_simple_indices` PNG | Stock uses pre-rendered `bbb_simple_indices` bitmap | Synthetic `Line` ticks + `facefont` `3/6/9` | `UNSURE_KEEP` | `MEDIUM` | Stock bitmap `bbb_simple_indices` gives exact tick/numeral geometry and AOD pair. |
| `MISSING` | `BBBNumeralDrawable` (`00, 05..55`) | Used only in `Bulbs` and `Arcs` layouts (`ive(13,14)`), NOT in `Simple` default | Absent (matches `Simple` default) | `UNSURE_KEEP` | `LOW` | Correctly omitted for `Simple` layout. |

---

---

### Rank 19: `large_scale` (`AccessibleWatchFaceService`)

#### Stock Element Inventory
- **Service / Builder:** `accessible/AccessibleWatchFaceService.java` → `jhm.aa(this, 0, 0, fmm(17), 254)` → virtual canvas **`192 × 192`** (`scale = 2.34375`), `backgroundColor = #FF000000`, `watch_face_accessible.xml` (`res/Ig.xml`).
- **Color Palette Mapping (`iwf.java`):**
  - `all_colorway` (**51 options**), `defaultOptionIndex = 42` = **`Spring`** (`pop08`: `c0 = #C7FF81` [lime], `c1 = #80FDD5` [mint]).
  - `iwf` swaps `c0`/`c1` vs `iqy`: `g() = c0` (`#C7FF81` lime) → **time digits** (`irj(8)`); `a() = b() = f() = c1` (`#80FDD5` mint) → **complication disc/arc/icon**!
- **Digital Clock (`fmm(17)`, `dkv(10..18)`, `iwi`, `eeo(3..6)`):**
  - Layout `[0]` `Circular` (**default**, `eeo(3)`): `StandardTimeElement` (`eiu.b = "h:mm"` 12h NO leading zero, `eiu.a = "HH:mm"` 24h) at `iwi.a = (0, 36.67, 192, 96)/192` → **`(0, 85.9, 450×139.1)`**, size `64.0 * 2.34375` = **`150.0px`**, font `google_sans_clock_po_spac_0.02_wght_475.ttf` (ambient: **`wght_300`**, smooth 11-step weight transition `hru.k`).
  - Layout `[1]` `Linear` (`eeo(6)`): horizontal time shifted down to `iwi.b = (0, 62, 192, 121.33)` → `(0, 145.3, 450×139.1)`.
  - Layout `[2]` `Stacked Time` (`eeo(4)`): stacked hours/minutes on left (`iwi.c/d`, size `57.9526` = `135.8px`, `SWNG_-50` font, ambient `wght_400`).
  - Layout `[3]` `Just Time` (`eeo(5)`): huge centered stacked hours/minutes (`iwi.e/f`, size `82.0` = `192.2px`, ambient `wght_300`).
- **Complication Slots (`fmm(15)`, `ilk(8,9)`, `watch_face_accessible.xml`):**
  - **At most 1 slot enabled in any layout!**
  - Layout `[0]` `Circular` (**default**): ONLY Slot `0` (large bulb, `ikb`, `google_sans_bold`, `bulb_supported_types`): `(59.03, 99, 132.97, 172.94)/192` → **`450px: x=138.4, y=232.0, w=173.3, h=173.3`** (default: Fitbit HR).
  - Layout `[1]` `Linear`: ONLY Slot `1` (top linear, `iki`, `SHORT_TEXT` ONLY): `(34.75, 29, 157.75, 51)/192` → **`450px: x=81.4, y=68.0, w=288.3, h=51.6`** (default: DayOfWeekAndDayOfMonth).
  - Layout `[2]` `Stacked Time`: ONLY Slot `0` moved to `(103.03, 54, 176.97, 127.94)/192` → `(241.5, 126.6, 173.3×173.3)`.
  - Layout `[3]` `Just Time`: 0 slots.
- **Configurations (`watch_face_accessible.xml`):**
  - `COLORWAYS`: `all_colorway` (**51 options**, default idx 42 `Spring`).
  - `COMPLICATIONS_LAYOUT_STYLES`: **4 options** (`Circular` [default=0], `Linear`, `Stacked Time`, `Just Time`).
  - Flavors (6): `flavor_cantaloupe_circular`, `flavor_spring_linear`, `flavor_stream_stacked_time`, `flavor_bubble_gum_just_time`, `flavor_pomelo_circular`, `flavor_spearmint_stacked_time`.

#### WFF Element Inventory
- **Metadata:** `CLOCK_TYPE=DIGITAL`, `PREVIEW_TIME=10:09:36`.
- **UserConfigurations:** **NONE**.
- **Scene (`#FF000000`):**
  - `DigitalClock`: `TimeText format="hh:mm" hourFormat="SYNC_TO_DEVICE"` at `x=2 y=84 w=450 h=139`, `facefont` `size=152 weight=BOLD`, color `#FFD3FF89`, ambient `alpha=190`.
  - `ComplicationSlot slotId="0"` at `x=138 y=231 w=174 h=174`, `BoundingOval`, `EMPTY`, 8 types (adds `LONG_TEXT`, `PHOTO_IMAGE`). Well-structured bulb internals: disc `#1E80FDD5`, icon/progress `#FF80FDD5`, stroke `15.5px`, rating dot `32/20px`, proper `GOAL_PROGRESS_VALUE` expression, conditional `SHORT_TEXT`/`RANGED_VALUE`.
  - **EXTRA `ComplicationSlot slotId="toplinear"`** at `x=100 y=24 w=250 h=36`, `BoundingBox`, `EMPTY`, **7 types** (`SHORT_TEXT..GOAL_PROGRESS`) — rendered simultaneously with Circular bulb `slotId="0"`!
- **Res Assets:** Unused `bg.png`, `heart_glyph.png`, `hour_hand.png`, `minute_hand.png`, `second_hand.png`, `drawable-nodpi/bf_0..9.png`, `bf_colon.png`; `font/facefont.ttf`, `compfont.ttf`.

#### Diff Table (`large_scale`)

| Category | Element | Stock (450px) | WFF | Classification | Severity | Notes |
|---|---|---|---|---|---|---|
| `EXTRA` | Simultaneous `toplinear` complication slot (`watch_face_accessible.xml`) | `Circular` default layout has **ONLY 1 slot** (`slot 0` bulb); `Linear` slot (`slot 1`) is NEVER shown together with `slot 0` (and sits at `(81.4, 68.0, 288.3×51.6)` supporting `SHORT_TEXT` ONLY) | Renders **BOTH** `slotId="0"` AND `slotId="toplinear"` (`100,24,250×36`, 7 types) simultaneously | `UNAMBIGUOUS_FIX` | `CRITICAL` | Remove `slotId="toplinear"` to match stock `Circular` layout (and avoid cramped `y=24` top slot). |
| `CONFIG_DIFF` | `COLORWAYS` (`all_colorway` + `iwf`) | 51 options, default idx 42 `Spring` (`#C7FF81` time, `#80FDD5` complication) | None (hardcoded) | `UNAMBIGUOUS_FIX` | `HIGH` | Add `ColorConfiguration` with stock `all_colorway` (default Spring), mapping `c0` to time and `c1` to complication accent. |
| `CONFIG_DIFF` | 4 layouts (`Circular`, `Linear`, `Stacked Time`, `Just Time`) | 4 layouts switching between 1 bulb, 1 top linear, 1 right bulb, or 0 slots | Single hybrid layout | `WFF_LIMITATION` | `HIGH` | Spec: `complicationSlotElement.xsd:35-56` has no `<Transform>` (cannot move slot 0 from bottom to right) and `sceneElement.xsd:45`/`listConfigurationElement.xsd:23-39` forbid conditional slot sets in WFF v4 (`ListOption/@complicationSlotIds` is WFF v5). |
| `WRONG_GEOMETRY` | 12h leading zero & `x=2` offset (`StandardTimeElement`, `iwi.a`) | `eiu.b = "h:mm"` (no leading zero in 12h), `x=0, y=85.9, w=450, h=139.1`, size `150.0px` | `format="hh:mm"` (leading zero in 12h), `x=2 y=84 w=450 h=139` (shifted 2px right, clipped at 452), size `152px` | `UNAMBIGUOUS_FIX` | `HIGH` | Condition on `[IS_24_HOUR_MODE]` for `HH:mm` vs `h:mm`; fix `x="0" y="86" size="150"`. |
| `WRONG_AMBIENT` | Ambient font weight (`fmm(17)`) | Transitions font weight `475 → 300` (`google_sans_clock_po_spac_0.02_wght_300.ttf`) at full alpha | Keeps `BOLD` weight, dims `alpha=190` | `UNAMBIGUOUS_FIX` | `HIGH` | Bundle stock `wght_300` TTF and swap `DigitalClock` layer in `AMBIENT` mode. |
| `WRONG_COLOR` | Time text color (`jac.aN` `pop08`, `iwf`) | `Spring` `c0 = #FFC7FF81` | `#FFD3FF89` (washed-out yellow-green) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Fix to exact `#FFC7FF81`. |
| `WRONG_GEOMETRY` | Bulb `RANGED_VALUE` / `GOAL` arc stroke (`ikb`, `ika`) | Stock scales `ika` (`4.0 * 4.03`? Check: bulb diam `73.94` vs `43` → scale `173.3/43 = 4.03`, `4.0 * 4.03 = 16.1px`, score indicator `9.0 * 4.03 = 36.3px`) | Stroke `15.5px`, rating dot `32/20px` (very close!) | `UNSURE_KEEP` | `LOW` | Very close to scaled `ikb` metrics (`15.5` vs `16.1px`, `32` vs `36px`). |
| `WRONG_FONT` | Time font `weight="BOLD"` vs `wght_475` | `google_sans_clock_po_spac_0.02_wght_475.ttf` (medium weight `475`) | `facefont` with `weight="BOLD"` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Use stock `wght_475` TTF with `weight="NORMAL"` so Android doesn't fake-bold it. |
| `EXTRA` | Unused `hour_hand`, `minute_hand`, `second_hand`, `heart_glyph`, `bf_*`, `bg.png` | None | 16 unused PNGs in `res/drawable/` & `drawable-nodpi/` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Clean up dead assets. |
| `EXTRA` | Bulb `supportedTypes` (`LONG_TEXT`, `PHOTO_IMAGE`) | `bulb_supported_types` (6 types) | 8 types | `UNAMBIGUOUS_FIX` | `MEDIUM` | Trim extra `LONG_TEXT`, `PHOTO_IMAGE`. (Default `EMPTY` matches owner rule.) |
| `WRONG_WIDGET_INTERNAL` | `SHORT_TEXT` 3-row title/text sizes (`ikb.H` / `ikb.J`) | `ikb` scales `J` (`title` max `14×4.03=56px`) & `H` (`text` max `9×4.03=36px`) when icon+title present | `TITLE` `56px` and `TEXT` `34px` in `ls0_st_0` | `UNSURE_KEEP` | `LOW` | Matches `ikb`'s `J`/`H` size maps (`14` vs `9`); keep as-is. |

---

### Rank 20: `arts_culture` (`artsandculture` / `ArtsAndCultureWatchFaceService`)

#### 1. Stock Element Inventory
- **Canvas & Scale**: `section#unified-view-scaler { width: 456; height: 456; }` (`artsandculture/main.css:2`). Scale to 450px = `0.986842`.
- **Configurations** (`xml/watch_face_artsandculture`):
  - No `ColorUserStyleSetting` (colors `color-a`, `color-b` are extracted dynamically from the current daily artwork; `theme.css:21-26` fallback: `color-a=#DEB3D5`, `color-b=#FCEC96`, `color-c=#5A636B`, `color-d=#6E869C`).
  - `COMPLICATIONS_LAYOUT_STYLES`: 2 options (`Standard` [0 slots], `Arcs` [4 corner `ComplicationArc` slots 0–3]). **Default**: `defaultOptionIndex=0` → **`Standard`** (0 slots).
  - Orientation media query: `Portrait` (default when `orientation=null`, matching default painting *Cypresses* by Van Gogh) vs `Landscape`.
- **Artwork & Logo** (`symbols/artwork.defs`, `main.css:30-39,173,251`):
  - `#art-container` (Portrait Standard): `x: 50%; y: 80; width: 220; height: 312; anchor: top-middle` → 450px: `(116.4, 78.9, w=217.1, h=307.9)`.
  - **Ambient**: `#art-work` fades to `opacity: 0; display: none` in AOD (`main.css:34-39`).
  - `#gac-logo`: `images-456x456/desc_icn.png`, `x: 50%; y: 100%-7; width: 32; height: 39; anchor: bottom-middle` → 450px: `(209.2, 404.6, w=31.6, h=38.5)`, `class='color-a'`.
- **Clocks** (`symbols/digital_clock.defs`, `main.css:15,224-232,269-280`):
  - `Clock.format-12h: '%02d'` (always 2-digit zero-padded in 12h & 24h).
  - **Interactive `#main-clock`** (Portrait Standard): `textArc` with `y: 42; r: 50%-42` (= `186px` → diameter `372` → 450px: **diameter `367.1px`**, `r=183.6`), `font-family: GoogleSansFlex-600_R52_W120`, `font-size: 52` → `51.3px`. `#hour-text` at `start-angle: 24` (`color-a`), `#minute-text` at `start-angle: 51` (`color-b`). Fades to `opacity: 0` in AOD.
  - **Ambient `#main-clock-aod`** (Portrait Standard): `#vertical-clock` animates to `x: 50%` (`anchor: top-middle` → **centered at x=225**, left edge `x = 225 - 90 = 135`), `y: 20` (`19.7px`), `width: 182.4` (`180px`), `height: 386` (`380.9px`). Stacked hour (`color-a`) over minute (`color-b`), `GoogleSansFlex-400_R52_W60`, **`font-size: 214` → `211.2px`** (regular weight 400).
- **Date Text** (`symbols/date_text.defs`, `main.css:11-12,234-248,260-267`):
  - `font-family: GoogleSansFlex-600_R52_W120`, `font-size: 24` (`23.7px`), **`text-transform: uppercase`**.
  - `#vertical-month-date`: `x: 92; y: 180; width: 52; height: 48; anchor: top-right` → 450px: `x=39.5, y=177.6, w=51.3, h=47.4`. Contains `#month-text` (`%b`, `color-b`, right-aligned) over `#date-text` (`%e` non-zero-padded, `color-b`, right-aligned). **AOD**: moves to `y: 214` (`211.2px`).
  - `#day`: `x: 358; y: 270; width: 72; height: 24; anchor: top-left` → 450px: `x=353.3, y=266.4, w=71.1, h=23.7`. Contains `#day-text` (`%a`, `color-a`, left-aligned). **AOD**: moves to `y: 214` (`211.2px`).
- **Complications**: None in default `Standard` layout (`Arcs` adds 4 corner `ComplicationArc` slots 0–3, `width: 100%-36`, `arc-width: 10`, `font-size: 24`).

#### 2. WFF Element Inventory (`watch-faces/arts_culture/src/main/res/raw/watchface.xml`)
- **Metadata**: `CLOCK_TYPE=DIGITAL`, `PREVIEW_TIME=10:09:36`.
- **UserConfigurations**: NONE.
- **Scene (`#FF000000`)**:
  - `PartImage bg` (450×450; artwork non-black bbox `(115, 77, 221×313)` — close to stock `(116, 79, 217×308)`), `AMBIENT alpha=110`.
  - `Group artsInteractive` (`AMBIENT alpha=0`): `TextCircular` (`width=404, height=404`, `size=50 BOLD`): hour `startAngle=10..38` (`#FFCDE8A0`, `[HOUR_1_12]` unpadded in 12h; 2-digit in 24h), minute `startAngle=37..65` (`#FFA8DCD8`, `[MINUTE_Z]`).
  - `Group artsAmbient` (`alpha=0`, `AMBIENT alpha=255`): two `DigitalClock`/`TimeText` at **`x="225"`** `y="20"` & `y="210"`, `width="180" height="190"`, `size="168" weight="BOLD"`, colors `#FFCDE8A0` & `#FFA8DCD8`.
  - 3 `PartText` date nodes (`AMBIENT alpha=220`): Month `[MONTH_S]` (`39, 176, 52×28`, `#FFBFE8F5`), Day `[DAY_Z]` (`39, 200, 52×28`, `#FFBFE8F5`), Weekday `[DAY_OF_WEEK_S]` (`353, 266, 72×28`, `#FFC8E88A`).
  - Bottom `&` `PartText` (`195, 396, 60×52`, `size=44 BOLD`, `#FF6E7A54`, `AMBIENT alpha=220`).

#### 3. Diff Table (`arts_culture`)

| Category | Element | Stock (450px) | WFF | Classification | Severity | Notes |
|---|---|---|---|---|---|---|
| `WRONG_AMBIENT` | AOD vertical clock X position (`artsAmbient`) | `#vertical-clock` animates to `x: 50%; anchor: top-middle` (`artsandculture/main.css:228,280`) → centered at `x=225` (`x=135, width=180`) | `x="225" width="180"` (top-left anchored → spans `x=225..405`, centered at `x=315`!) | `UNAMBIGUOUS_FIX` | `CRITICAL` | AOD clock is shifted 90px off-center into the right half of the watch face, overlapping weekday text |
| `WRONG_AMBIENT` | Artwork visibility in AOD | `#art-work .anim-lopower.anim-opacity { to: 0 }` & `display: none` (`artsandculture/main.css:35-39`) | `<Variant mode="AMBIENT" target="alpha" value="110"/>` (43% visible) | `UNAMBIGUOUS_FIX` | `HIGH` | Stock completely hides the painting in AOD for OLED power/burn-in compliance and legibility behind the large AOD clock |
| `WRONG_FONT` | AOD vertical clock size & weight | `GoogleSansFlex-400_R52_W60`, `font-size: 214` → `211px` regular (`artsandculture/main.css:231`) | `size="168" weight="BOLD"` | `UNAMBIGUOUS_FIX` | `HIGH` | AOD digits are 20% too small and bold instead of thin/regular weight |
| `WRONG_GEOMETRY` | Interactive curved clock radius | `y: 42; r: 50%-42` = `186px` → 450px diameter `367.1px` (`artsandculture/main.css:224`) | `TextCircular width="404" height="404"` (`r=202px`) | `UNAMBIGUOUS_FIX` | `HIGH` | Curved time sits ~18.5px too far outward near screen edge instead of framing the artwork |
| `WRONG_DEFAULT` | Interactive 12h clock leading zero | `Clock.format-12h: '%02d'` (`artsandculture/main.css:15`) — always zero-padded (`09`) | `[HOUR_1_12]` formatted with `%d` (renders `9` without leading zero) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Use `[HOUR_1_12_Z]` (or `floor([HOUR_1_12]/10)` + `%10`) to match `%02d` |
| `WRONG_COLOR` | Palette consistency across clock, date, and logo | Strictly 2 palette colors: `color-a` (hour, weekday, logo) and `color-b` (minute, month, date) (`date_text.defs:25-45`, `digital_clock.defs:11,28`, `artwork.defs:74`) | 5 distinct colors (`#CDE8A0`, `#A8DCD8`, `#BFE8F5`, `#C8E88A`, `#6E7A54`) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Unify hour/weekday/logo to `color-a` and minute/month/date to `color-b` |
| `WRONG_DEFAULT` | Date format & uppercase transform | `%b`, `%e` (no leading zero), `%a`, all `text-transform: uppercase` (`artsandculture/main.css:12`, `date_text.defs:25-45`) | `[DAY_Z]` (zero-padded) and no `<Upper>` wrapper on month/weekday | `UNAMBIGUOUS_FIX` | `MEDIUM` | Switch `[DAY_Z]` → `[DAY]` and wrap `[MONTH_S]`/`[DAY_OF_WEEK_S]` in `<Upper>` |
| `WRONG_AMBIENT` | Date/weekday Y shift in AOD | `#vertical-month-date` moves `y: 180→214` (`211px`) and `#day` moves `y: 270→214` (`211px`) (`artsandculture/main.css:260-267`) | Static `y=176`/`266` in both interactive and AOD | `UNAMBIGUOUS_FIX` | `LOW` | Duplicate date `PartText`s inside `artsInteractive`/`artsAmbient` groups at `y=211` for AOD |
| `WRONG_GEOMETRY` | Bottom `&` logo size/style | `desc_icn.png` `32×39` (`31.6×38.5px`) at `bottom=443.1` (`y=404.6`), `color-a` (`main.css:173`) | Literal `&` glyph in `facefont` size 44 (`60×52` at `y=396`), muted `#FF6E7A54` | `UNAMBIGUOUS_FIX` | `LOW` | Size and color diverge from `32×39` `color-a` badge |
| `MISSING` | Daily artwork feed & dynamic palette extraction | Fetches daily artworks + extracts `color-a`/`color-b` (`ArtsAndCultureWatchFaceService.java`) | Single static portrait painting baked in `bg.png` | `WFF_LIMITATION` | `HIGH` | WFF v4 cannot fetch network images or compute dynamic palettes |
| `MISSING` | Interactive More Info & expanded overlay screens | Tap artwork → morph corners, show museum/title/artist/back/send-to-phone (`artwork_moreinfo.defs`) | Not present | `WFF_LIMITATION` | `MEDIUM` | Spec: `eventTriggerType.xsd:19-27` restricts `TAP` to `<Images>`/`<AnimatedImages>`/`<Photos>`/`<AnimationController>`, and `launchElement.xsd:18-41` only launches apps/shortcuts — no multi-screen tap state machine in WFF v4. |
| `CONFIG_DIFF` | `Arcs` layout (4 corner `ComplicationArc` slots) | `COMPLICATIONS_LAYOUT_STYLES`: `Standard` (default, 0 slots) vs `Arcs` (4 slots) | Only default `Standard` (0 slots) | `WFF_LIMITATION` | `MEDIUM` | Spec: `sceneElement.xsd:45` places `ComplicationSlot` directly under `Scene` only (`listConfigurationElement.xsd:23-39`/`conditionElement.xsd:27-35` forbid it); `ListOption/@complicationSlotIds` is WFF v5 (`documents/5/userConfiguration/userConfigurationsElement.xsd:80-88`). |
| `MISSING` | `Landscape` artwork orientation layout | Switches clock/date/artwork geometry for landscape paintings (`main.css:328-429`) | Portrait only | `WFF_LIMITATION` | `LOW` | Dependent on dynamic artwork orientation |
| `WRONG_GEOMETRY` | Artwork bbox slight difference | `(116.4, 78.9, 217.1×307.9)` (`main.css:251`) | `bg.png` artwork bbox `(115, 77, 221×313)` | `UNSURE_KEEP` | `LOW` | Within 2–5px of stock portrait box |
| `EXTRA` | Unused hand drawables & bitmap font PNGs | Pure digital face | `hour_hand.png`, `minute_hand.png`, `second_hand.png`, `bf_*.png` in `res/` | `UNSURE_KEEP` | `LOW` | Unused resources |

---

---

### Rank 21: `pilot_bold` (`PilotBoldWatchFaceService`)

#### 3.1 Stock Element Inventory
- **Canvas**: `192 × 192` (`jhm.aa(this, 0, 0, new jqp(this, 19), 254)` → `scale = 2.34375`). Background `#FF000000`.
- **Ticks (`jqp:18` → `jrc:5`, `jaf.l,a`)**:
  - 2 tick styles: `jaf.l` (`tickstyle_cardinal_iv` with dedicated ambient drawable **`tickstyle_cardinal_iv_ambient`**!) and `jaf.a` (`None`).
- **Numerals (`PilotBoldTextElement`, `jrk`, `jrl.a`, `jpo:14-16`)**:
  - Cardinal numerals only (`12, 3, 6, 9` subset per layout `jrf`: `DATE` hides `3`; `NUMERALS` shows all 4; `INFO_I` hides `6`; `INFO_II` hides `3` and `9`).
  - Font: `gwvariablebeta_vf.ttf`, `wdth=120`, `ROUN=50`; **interactive `wght=450`** (`jpo:14`), **ambient `wght=200`** (`jpo:15`, animated via `jpo:16`!).
  - Size `49.0f` (**`114.8px`**), `letterSpacing = 3.0f / 49.0f = 0.0612`, vertical offset `s=56.0f` (`131.25px` → `12` center `y=93.75`, `6` center `y=356.25`), horizontal offset `r=60.0f` (`140.6px` → `9` center `x=84.4`, `3` center `x=365.6`), `color-a` (`jri:0`).
- **Date (`jrc:11`, `jrl.b`, `StandardDateElement`)**:
  - `RectF(145.83, 87.5, 171.83, 105.0)` → `[341.8, 205.1, 402.7, 246.1]` (`60.9×41.0px`), stroke `1.5f` (`3.5px`) in `color-a`, text `#FFFFFF` `12.0f` (`28.1px`). Enabled only in `DATE` layout (`jrl.d`).
- **Clock / Hands (`jqp:19`, `jar.j/a/e` + shadows `jar.b/f`)**:
  - **Hour (`jar.j`)**: Solid filled pill (`w=31.6px`, `len=152.3px`, `tail=17.6px`) in `color-a`, switching to **hollow outline (`w=35.2px`, `stroke=3.5px`)** in ambient.
  - **Minute (`jar.a`)**: `w=8.2px`, `len=203.9px`, `tail=4.7px`, `#FFFFFF`.
  - **Second (`jar.e`)**: `w=2.3px`, `len=206.3px`, `tail=1.2px`, `color-c`, center dot `diam 9.4px`, hidden in ambient.
- **Complication Slots (`jqp:17`, `jrc:2-4`, `jrl.c-e`)**:
  - **3 standard bulb slots** (`hru.h` → `ikb`, font `google_sans_bold`):
    - Slot `0`: `rwf_id_pilotbold_bottom_center_bulb_complication` (6 o'clock — used in `Info I`)
    - Slot `1`: `rwf_id_pilotbold_left_bulb_complication` (9 o'clock — used in `Info II`)
    - Slot `2`: `rwf_id_pilotbold_right_bulb_complication` (3 o'clock — used in `Info II`)
- **Configurations (`jqp:18`, `jrc:5-10`, `izd:17,18`)**:
  - `COLORWAYS`: **35 options** (`jac.b()`).
  - `TICK_STYLES`: **2 options** (`Cardinal IV`, `None`).
  - `COMPLICATIONS_LAYOUT_STYLES`: **4 options** (`Date`, `Numerals`, `Info I` [1 bulb at 6], `Info II` [2 bulbs at 9 & 3]).
  - `SECONDS`: **2 options** (`On` / `Off`).

#### 3.2 WFF Element Inventory (`watch-faces/pilot_bold/src/main/res/raw/watchface.xml`)
- **Metadata**: `CLOCK_TYPE=ANALOG`, `PREVIEW_TIME=10:09:36`.
- **UserConfigurations**: `ColorConfiguration id="themeColor"` (`defaultValue="sage"`, 4 options: `sage`, `blue`, `pink`, `amber`); `ListConfiguration id="tickStyle"` (`defaultValue="cardinal"`, 2 options: `cardinal`, `none`). Missing layout & seconds configs.
- **Scene (`#FF000000`)**:
  - `tickStyle` `cardinal` (12 thick ticks `thickness=7` + endcap ellipses + 48 thin ticks `thickness=1.2`, ambient `alpha=150`), `none` (empty group).
  - Hardcoded `DATE` layout numerals: `12` (`y=29, h=130`), `6` (`y=293, h=130`), `9` (`x=24, w=120`), `facefont`, `size=113`, `weight=BOLD`, ambient `alpha=160`.
  - Date box `x=340 y=203 w=65 h=45` (`thickness=3.5`), text `datefont` `size=28` `[DAY_Z]`.
  - **ZERO `<ComplicationSlot>` elements.**
  - `<AnalogClock>`: `HourHand` (`35×152`, solid PNG, `y=90`, `pivotY=0.88816`, `tintColor=themeColor.1`, ambient `alpha=160`), `MinuteHand` (`9×204`, `y=26`, `pivotY=0.97549`, ambient `alpha=160`), `SecondHand` (`3×208`, `y=18`, `pivotY=0.99519`, `tintColor=themeColor.2`, ambient `alpha=0`). Center dot `x=220 y=220 w=10 h=10` in `themeColor.2`, ambient `alpha=0`.

#### 3.3 Diff Table (`pilot_bold`)

| Category | Element | Stock (450px) | WFF | Classification | Severity | Notes |
|---|---|---|---|---|---|---|
| `MISSING` | 3 Complication Slots (Slots 0, 1, 2) | 3 bulb slots (`jqp:17`, `jrl.c-e`): `0`=bottom (6h), `1`=left (9h), `2`=right (3h) (`ikb`, `google_sans_bold`) | **0 `<ComplicationSlot>` elements** | `UNAMBIGUOUS_FIX` | `CRITICAL` | Add 3 bulb `<ComplicationSlot>`s (IDs 0–2, `EMPTY` default, theme-colored `ikb` layouts). |
| `CONFIG_DIFF` | Layout styles (`COMPLICATIONS_LAYOUT_STYLES`) | 4 layouts (`jrc:6-10`, `PilotBoldTextElement:88-90`): `Date` (hides 3, shows date), `Numerals` (12,3,6,9), `Info I` (hides 6, 1 bulb), `Info II` (hides 3&9, 2 bulbs) | Missing (`Date` layout hardcoded permanently) | `UNAMBIGUOUS_FIX` | `HIGH` | Add `ListConfiguration` controlling visibility of `3`, `6`, `9`, and date window. |
| `CONFIG_DIFF` | Seconds toggle (`izd:17`) | `On` / `Off` user setting (`jaq:14`) | Missing | `UNAMBIGUOUS_FIX` | `MEDIUM` | Add `BooleanConfiguration` for second hand + center dot. |
| `CONFIG_DIFF` | Colorways (`COLORWAYS`) | 35 palettes from `jac.b()` (`izd:18`) | Only 4 options (`sage`, `blue`, `pink`, `amber`) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Expand `ColorConfiguration` to stock `jac.b()` palettes. |
| `WRONG_AMBIENT` | Hour hand ambient style | `jar.j` (`jaq:3,4`, `izt:11`) switches from solid fill to hollow outline (`stroke 3.5px`) in ambient | Solid `hour_hand.png` dimmed to `alpha=160` | `UNAMBIGUOUS_FIX` | `HIGH` | Swap to hollow outline hour-hand resource in ambient. |
| `WRONG_AMBIENT` | Numerals ambient weight | `jpo:14,15`: interactive `wght=450`, **ambient `wght=200`** (thin/extra-light) | Same `weight="BOLD"` font dimmed to `alpha=160` | `UNAMBIGUOUS_FIX` | `HIGH` | Use `weight="EXTRA_LIGHT"` (or light ambient font variant) in ambient `<PartText>`. |
| `WRONG_AMBIENT` | Ambient ticks | `jaf.l` specifies dedicated `tickstyle_cardinal_iv_ambient` (outlined/minimal ticks) | Same thick filled ticks dimmed to `alpha=150` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Hide 48 minor ticks / outline major ticks in ambient. |
| `WRONG_FONT` | Numeral size & weight | `jrk:647`: `49.0f * 2.34375 = 114.8px`, `wght=450`, `letterSpacing=0.061` (`jrg:447`) | `size="113"`, `weight="BOLD"`, default letter spacing | `UNAMBIGUOUS_FIX` | `LOW` | Adjust size to `115`, `weight="MEDIUM"`/`450` (check font file). |
| `WRONG_COLOR` | `pink` & `amber` palette hexes | `A21` Pink `color-c = #FFDD56E9` (`jac:173`); `amber` non-stock | `pink` `.2` `#FFE040FB`; invented `amber` | `UNAMBIGUOUS_FIX` | `LOW` | Match stock `jac.b()` hexes. |
| `WRONG_GEOMETRY` | Hour/minute/second hand details | `MinuteHand` `w=8.2px`, `SecondHand` `w=2.3px`, `center dot` `9.4px` | `9px` / `3px` / `10px` (within ~1px) | `UNSURE_KEEP` | `LOW` | Already very close to stock geometry. |
| `WFF_LIMITATION` | Dynamic slot count & weight morph animation | Conditional slots per layout + `ValueAnimator` variable-font weight morph (`jpo:16`, `jqp:20`) | WFF v4 has static slots and instant ambient swap | `WFF_LIMITATION` | `MEDIUM` | Inherent WFF v4 limitation. |
| `WFF_LIMITATION` | Hand shadows | `jar.b`/`jar.f` shadow bitmaps | Not rendered | `WFF_LIMITATION` | `LOW` | Minor depth polish. |

---

---

### Rank 22: `pilot` (`PilotWatchFaceService`)

#### 2.1 Stock Element Inventory
- **Canvas**: `192 × 192` (`jhm.aa(this, 0, 0, new jqp(this, 16), 254)` → `scale = 2.34375`). Background `#FF000000`.
- **Ticks (`jqp:15` → `jrb:1`, `jaf.m,n`)**:
  - 2 tick styles: `jaf.m` (`tickstyle_dots`, Dots) and `jaf.n` (`tickstyle_dashes`, Dashes), tinted `color-a`.
- **Numerals (`PilotTextElement`, `jrc:1`, `jra.b`, `jre`)**:
  - Cardinal (`12, 3, 6, 9` subset per layout: `DATE`=[12,6,9], `NUMERALS`=[12,3,6,9], `INFO_I`=[12,6], `INFO_II`=[]): `gwvariablebeta_vf.ttf` (`wght=350, wdth=240, ROUN=100`, `letterSpacing=0.01f`), size `33.0f` (**`77.3px`**), offsetX `63.0f` (`147.7px`), offsetY `62.0f` (`145.3px`), `color-a`.
  - Non-cardinal (`1,2,4,5,7,8,10,11`): `gwvariablebeta_vf.ttf` (`wght=600, wdth=110, ROUN=100`, `letterSpacing=0.01f`), size `20.0f` (**`46.9px`**), offsetX `66.0f` (`154.7px`), offsetY `66.0f` (`154.7px`), `color-a`. Drawn **upright** or along circle (in `PilotTextElement.e`, `canvas.drawText` uses `sin/cos` offsets — wait: let's verify rotation below; `jre` has no rotation field, `PilotTextElement` is `UNSURE_KEEP` on rotation due to JADX skip on `e()`, while size `46.9px` is unambiguous from `jrc:163`).
  - Ambient: `jqu:16` sets `visible = true` in regular ambient (hidden only in ambient lite `jqu:17`).
- **Date (`jrc:0`, `jrd.b`, `StandardDateElement`)**:
  - `RectF(145.83, 87.5, 171.83, 105.0)` → `[341.8, 205.1, 402.7, 246.1]` (`60.9×41.0px`), stroke `1.5f` (`3.5px`) in `color-a`, text `#FFFFFF` `12.0f` (`28.1px`), `gwvariablebeta_vf_spac_0.025_wght_600_wdth_125_ROUN_0.ttf`. Enabled only in `DATE` layout (`jrd.a`).
- **Clock / Hands (`jqp:16`, `jar.m/a/e` + shadows `jar.b/f`)**:
  - **Hour (`jar.m` / `jao:0,9,10`)**: **Hollow outline** (`hour-hand-outline` `w=15.0` [35.2px], `len=65.0` [152.3px], `offset=-7.5` [tail 17.6px], `stroke=1.5` [3.5px], `r=7.5`) over `hour-hand-black` (`w=12.0, len=62.0, alpha=0.4` black fill), colored `color-a`.
  - **Minute (`jar.a`)**: `w=3.5` (`8.2px`), `len=87.0` (`203.9px`), `offset=-2.0` (`4.7px` tail), `#FFFFFF`.
  - **Second (`jar.e`)**: `w=1.0` (`2.3px`), `len=88.0` (`206.3px`), `offset=-0.5` (`1.2px` tail), `color-c`, center dot `r=2.0` (`diam 9.4px`), both hidden in ambient.
- **Complication Slots (`jqp:14`, `jrd.c-f`)**:
  - **4 standard bulb slots** (`hru.h` → `ikb`, font `google_sans_bold`):
    - Slot `0`: `rwf_id_pilot_left_bulb_complication` (9 o'clock)
    - Slot `1`: `rwf_id_pilot_top_center_bulb_complication` (12 o'clock)
    - Slot `2`: `rwf_id_pilot_right_bulb_complication` (3 o'clock)
    - Slot `3`: `rwf_id_pilot_bottom_center_bulb_complication` (6 o'clock)
  - Enabled in `Info I` (2 bulbs: left & right) and `Info II` (4 bulbs: all 4).
- **Configurations (`jqp:15`, `jqr:17-20`, `izd:17,18`)**:
  - `COLORWAYS`: **35 options** (`jac.b()`).
  - `TICK_STYLES`: **2 options** (`Dots` `jaf.m`, `Dashes` `jaf.n`).
  - `COMPLICATIONS_LAYOUT_STYLES`: **4 options** (`Date`, `Numerals`, `Info I` [2 bulbs], `Info II` [4 bulbs]).
  - `SECONDS`: **2 options** (`On` / `Off`).

#### 2.2 WFF Element Inventory (`watch-faces/pilot/src/main/res/raw/watchface.xml`)
- **Metadata**: `CLOCK_TYPE=ANALOG`, `PREVIEW_TIME=10:09:36`.
- **UserConfigurations**: `ColorConfiguration id="themeColor"` (`defaultValue="sage"`, 4 options: `sage`, `blue`, `pink`, `amber`); `ListConfiguration id="tickStyle"` (`defaultValue="dots"`, 2 options: `dots`, `dashes`). Missing layout & seconds configs.
- **Scene (`#FF000000`)**:
  - `tickStyle` `dots` (4 cardinal 17px ellipses + 8 hour lines + 48 min lines, ambient `alpha=150`) and `dashes` (60 lines, ambient `alpha=150`).
  - Hardcoded `DATE` layout numerals: `12`, `6`, `9` (`facefont`, `size=77`, `weight=BOLD`, ambient `alpha=160`); non-cardinals `1,2,4,5,7,8,10,11` (`noncard`, `size=44`, `weight=BOLD`, rotated `angle=±30/±60`, ambient `alpha=160`).
  - Date box at `x=340 y=203 w=65 h=45` (`cornerRadius=11`, `thickness=3.5`), text `datefont` `size=28` `[DAY_Z]`.
  - **ZERO `<ComplicationSlot>` elements.**
  - `<AnalogClock>`: `HourHand` (`35×152`, hollow PNG `centerA=0`, `y=90`, `pivotY=0.88816`, `tintColor=themeColor.1`, ambient `alpha=160`), `MinuteHand` (`9×204`, `y=26`, `pivotY=0.97549`, ambient `alpha=160`), `SecondHand` (`3×208`, `y=18`, `pivotY=0.99519`, `tintColor=themeColor.2`, ambient `alpha=0`).
  - Center dot `x=220 y=220 w=10 h=10` in `themeColor.2`, ambient `alpha=0`.

#### 2.3 Diff Table (`pilot`)

| Category | Element | Stock (450px) | WFF | Classification | Severity | Notes |
|---|---|---|---|---|---|---|
| `MISSING` | 4 Complication Slots (Slots 0, 1, 2, 3) | 4 bulb slots (`jqp:14`, `jrd.c-f`): `0`=left, `1`=top, `2`=right, `3`=bottom (`ikb` style, `google_sans_bold`) | **0 `<ComplicationSlot>` elements** | `UNAMBIGUOUS_FIX` | `CRITICAL` | Add 4 bulb `<ComplicationSlot>`s (IDs 0–3, `EMPTY` default, theme-colored `ikb` layouts). |
| `CONFIG_DIFF` | Layout styles (`COMPLICATIONS_LAYOUT_STYLES`) | 4 layouts (`jqr:17-20`, `jra.b`): `Date` (12,6,9 + date), `Numerals` (12,3,6,9), `Info I` (12,6 + 2 bulbs), `Info II` (0 cardinals + 4 bulbs) | Missing (`Date` layout hardcoded permanently) | `UNAMBIGUOUS_FIX` | `HIGH` | Add `ListConfiguration` toggling cardinal numerals (3/6/9/12) and date box per layout. |
| `CONFIG_DIFF` | Seconds toggle (`izd:17`) | `On` / `Off` user setting (`jaq:14`) | Missing | `UNAMBIGUOUS_FIX` | `MEDIUM` | Add `BooleanConfiguration` for second hand + center dot. |
| `CONFIG_DIFF` | Colorways (`COLORWAYS`) | 35 palettes from `jac.b()` (`A02..A37`) (`izd:18`) | Only 4 options (`sage`, `blue`, `pink`, `amber`) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Expand `ColorConfiguration` to stock `jac.b()` palettes. |
| `WRONG_COLOR` | `pink` & `amber` palette hexes | `A21` Pink `color-c = #FFDD56E9` (`jac:173`); `amber` not in `jac.b()` | `pink` uses `#FFE040FB`; invented `amber` `#FFFFD54F/#FFF9AB78` | `UNAMBIGUOUS_FIX` | `LOW` | Fix `pink` `.2` to `#FFDD56E9` and replace `amber` with stock palette. |
| `WRONG_FONT` | Non-cardinal numerals font size | `jrc:163` (`jqzVar.p`): `20.0f * 2.34375` = **`46.9px`** (`wght=600, wdth=110`) | `size="44"` (`2.9px` too small) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Change non-cardinal `<Font size="44">` → `size="47"`. |
| `WRONG_FONT` | Cardinal numerals weight | `jrc:162` (`jqzVar.o`): `wght=350, wdth=240` (light-regular wide) | `weight="BOLD"` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Match `facefont` weight (`NORMAL`/baked wght=350) instead of forcing `BOLD`. |
| `WRONG_GEOMETRY` | Date day format (`[DAY_Z]`) | `StandardDateElement` formats day of month (verify 1 vs 2 digit padding — stock `mdn.t(..., 1, '0')` / `dd`) | `[DAY_Z]` (zero-padded `08`) | `UNSURE_KEEP` | `LOW` | Matches zero-padded 2-digit date window; keep unless single-digit confirmed. |
| `WRONG_GEOMETRY` | Non-cardinal numeral rotation | `PilotTextElement.e` (JADX method skipped; `jre` has radial offset fields `a,b,c,d`) | Rotated `angle="30/60/-60/-30"` | `UNAMBIGUOUS_FIX` | `HIGH` | Check stock `preview_pilot` — Pilot rotates non-cardinals tangentially (`±30/±60`) only if stock does; note `jrc:163` `jre` has no angle, so double-check against stock preview before changing. *(Flagged HIGH for visual check.)* |
| `WRONG_AMBIENT` | Hour hand inner dark fill | `jar.m` (`jao:10`) draws `hour-hand-black` (`alpha=0.4` black fill inside hollow outline) in interactive, hides/dims in ambient | Pure transparent hollow PNG (`centerA=0`) | `UNAMBIGUOUS_FIX` | `LOW` | Minor translucency inside hour hand; can be baked at 40% black fill in interactive PNG. |
| `WFF_LIMITATION` | Dynamic slot count per layout | `Date`/`Numerals`=0 slots, `Info I`=2 slots, `Info II`=4 slots | WFF v4 cannot enable/disable `ComplicationSlot` touch targets dynamically | `WFF_LIMITATION` | `MEDIUM` | Keep slots `EMPTY` by default; hide/mask non-active layouts visually. |
| `WFF_LIMITATION` | Hand shadows | `jar.b`/`jar.f` shadow bitmaps | Not separate dynamic shadows | `WFF_LIMITATION` | `LOW` | Minor depth polish. |

---

---

### Rank 23: `reveal` ← `reveal` (`RevealWatchFaceService`)

#### 5.1 Stock Element Inventory
- **Canvas**: `480×480` (`main.css:2`, scale `0.9375`). Background `#000000`.
- **Configurations** (`res/jO.xml`, `RevealWatchFaceService.java:208-225`, `res/Os.xml`):
  - `COLORWAYS` (`semantic_default_colorway`, 65 options, `defaultOptionIndex = 0` = `Semantic`: `#EBF1FF / #C2C6D2 / #919EB5 / #A8C7FA`).
    - `@media (colorway_mapping_id = Semantic)` (`main.css:470-480`): `ComplicationBulb.monochromatic-image / small-image #background-disc { fill: color-c; opacity: 0.2 }`, `ComplicationBulb arc / gradientArc { fill: color-d (#A8C7FA) }`, `ComplicationBulb.short-text .comp-image { fill: color-d }`, `ranged-value / goal-progress #background-arc { opacity: 0.2 }`, `ranged-value.comp-rating #indicator { fill: color-a }`.
  - `COMPLICATIONS_LAYOUT_STYLES` (2 options, `defaultOptionIndex = 0` = `linear`): `linear` (`0`) and `stacked` (`1`). Both layouts use the **exact same 6 bulb slots** (`0..5`)!
  - `BooleanUserStyleSetting` × 3: `VISIBILITY:Seconds` (default `true`), `VISIBILITY:Date` (default `true`), `VISIBILITY:Dynamic` (default `true` — tap `#tap-rect` to animate complications offscreen & enlarge clock!).
  - `UserStyleFlavors`: 6 flavors (`flavor_jade_linear`, `flavor_moonstone_stacked`, etc.).
- **Center Card & Date** (`main.view:25-33`, `main.css:122-152,334-352`, `RevealWatchFaceService.java:170`):
  - `rect#simple-rect`: `x=132, y=139, w=216, h=202, rx=50, ry=50, fill: color-c, opacity: 0.2` → 450px: `x=123.75, y=130.3, w=202.5, h=189.4, rx=46.9`, color `#33919EB5` (`#1D2024`).
  - `#date-text-container`: `x=188, y=155, w=108, h=32` → 450px: `x=176.25, y=145.3, w=101.25, h=30.0`, `font-size: 24` (`22.5px`), `fill: color-b (#C2C6D2)`.
    - `#day` (`%a` uppercase): right-aligned at `188+55 = 243 → 227.8px`.
    - `#date` pill (unpadded `"d"`): `x=188+59 = 247 → 231.6px`, `w=44 → 41.25px`, `h=32 → 30px`, `rx=8 → 7.5px`, `fill: color-b @ 0.3`; AOD swaps to hollow `#outer-rect` outline.
- **Digital Clock & Seconds Pill**:
  - **Linear layout (`0`, DEFAULT)** (`main.css:324-332`):
    - `#horizontal-clock`: `x=0, y=194, w=480, h=82` → `y=181.9, h=76.9`, `Clock.format-12h: '%d'` (UNPADDED!), `font-size: 80` (`75.0px`), `GoogleSansFlex-450` (AOD `350`), `fill: color-a (#EBF1FF)`.
    - `#second-text`: `x=204, y=289, w=68, h=36, rx=18` → `x=191.25, y=270.9, w=63.75, h=33.75, rx=16.9`, rect `color-d @ 0.3` (`#4DA8C7FA`), text `GoogleSansFlex-700_RW100` `font-size: 24` (`22.5px`) `color-d (#A8C7FA)`, hidden in AOD.
  - **Stacked layout (`1`)** (`main.css:136-145`):
    - `#split-digits`: `x=154, y=202, w=90, h=114` → `x=144.4, y=189.4, w=84.4, h=106.9`, `Clock.format-12h: '%02d'` (padded!), `font-size: 60` (`56.25px`), `GoogleSansFlex-450`, `fill: color-a (#EBF1FF)`.
    - `#second-text`: `x=256, y=202, w=68, h=112, rx=34` → `x=240.0, y=189.4, w=63.75, h=105.0, rx=31.9`, text `font-size: 32` (`30.0px`), `color-d (#A8C7FA)`, hidden in AOD.
- **Complication Slots (6 bulbs `0..5`)** (`res/jO.xml:84-176`, `symbols/complications.defs`, `main.css:44-98,157-164`):
  - Wrapper sections `#bulb-0..5` are `100×100` at `(12,190)`, `(108,348)`, `(276,348)`, `(368,190)`, `(276,32)`, `(108,32)` (450px: `(11.25,178.1)`, `(101.25,326.25)`, `(258.75,326.25)`, `(345.0,178.1)`, `(258.75,30.0)`, `(101.25,30.0)`).
  - Inner `<ComplicationBulb>` inherits `complication.css:4` **`width: 92; height: 92`** (`86.25×86.25px` in 450px)!
  - Supported: `bulb_supported_types`. Defaults: `0` Steps, `1` Weather, `2` Exercise, `3` HR, `4` Solar, `5` Calories.
  - Internals: `arc-width: 12` (`11.25px`), `Semantic` progress arc `fill: color-d (#A8C7FA)`, track `color-c @ 0.2 (#33919EB5)`, `SHORT_TEXT`/`MONOCHROMATIC_IMAGE`/`SMALL_IMAGE` disc `color-c @ 0.2 (#33919EB5)`, text `color-a (#EBF1FF)`, icons `color-d (#A8C7FA)`, `ranged-value`/`goal-progress` dot black `r=4` (`3.75px`), rating dot `r=7.5` black + `r=6` `color-a`.

#### 5.2 WFF Element Inventory (`watch-faces/reveal/src/main/res/raw/watchface.xml`)
- **Metadata**: `CLOCK_TYPE=DIGITAL`, `PREVIEW_TIME=10:09:36`.
- **UserConfigurations**: `ListConfiguration id="layout" defaultValue="linear"` (2 options: `linear`, `stacked`). No ColorConfiguration or Seconds/Date BooleanConfigurations.
- **Scene** (`#FF000000`):
  - `PartImage bg` (solid black `450×450`).
  - Center card `PartDraw`: `x=124, y=130, w=203, h=190, rx=47`, `#FF1C1F23`.
  - Date pill `PartDraw`: `x=232, y=145, w=41, h=30, rx=8`, `#4DCACEDA`, AOD `alpha=0`.
  - Weekday `PartText`: `x=160, y=144, w=66, h=30` (`END` at `226px`), `facefont` 22 BOLD `#FFCACEDA`, `[DAY_OF_WEEK_S]`, AOD `alpha=220`.
  - Day `PartText`: `x=232, y=144, w=41, h=30`, `facefont` 22 BOLD `#FFCACEDA`, `[DAY_Z]`, AOD `alpha=220`.
  - Layout `Condition` (`isStacked`):
    - `stacked`: `TimeText format="hh"` (`x=144, y=184, w=84, h=62`, `facefont` **`size="48" weight="BOLD"`** `#FFF2F8FF`) + `mm` (`y=240`) + seconds pill (`x=240, y=189, w=64, h=105, rx=32`, `#4DAECEFF` / `#FFAECEFF` 30 BOLD, AOD `alpha=0`).
    - `linear` (default): `TimeText format="hh:mm"` (`x=25, y=177, w=400, h=86`, `facefont` `size="75" weight="MEDIUM"` `#FFF2F8FF`) + seconds pill (`x=191, y=271, w=64, h=34, rx=17`, `#4DAECEFF` / `#FFAECEFF` 22 BOLD, AOD `alpha=0`).
  - 6 Bulb `ComplicationSlot`s (`bulb0..bulb5`, `92×92` with inner `BoundingOval x=3, y=3, w=86, h=86` → visual `86×86` at exact stock `(11,178)`, `(101,326)`, `(259,326)`, `(345,178)`, `(259,30)`, `(101,30)`, default `EMPTY`):
    - `SHORT_TEXT` disc `#33CACEDA`, untinted icon; `MONOCHROMATIC_IMAGE`/`SMALL_IMAGE` disc `#4DAECEFF` (30% blue!); `RANGED_VALUE`/`GOAL_PROGRESS` track `#4D8A94A8` (30%), **progress arc `#FFCACEDA` (grey!)**, untinted icons!
- **Fonts/Drawables**: `facefont.ttf` (w=90), `compfont.ttf` (w=200); unused `drawable/bf_*.png`.

#### 5.3 Diff Table (`reveal` vs `reveal`)

| Category | Element | Stock (450px) | WFF | Classification | Severity | Notes |
|---|---|---|---|---|---|---|
| `CONFIG_DIFF` | `UserConfigurations` (`COLORWAYS`) | 65 colorways (`res/Os.xml`, default `Semantic`: `#EBF1FF/#C2C6D2/#919EB5/#A8C7FA`) | Missing `<ColorConfiguration>` | `UNAMBIGUOUS_FIX` | `HIGH` | Expressible in WFF v4 |
| `CONFIG_DIFF` | Missing `Seconds` & `Date` toggles | `BooleanUserStyleSetting` `VISIBILITY:Seconds` (true) & `VISIBILITY:Date` (true) (`res/jO.xml:61-74`, `main.css:274-317`) | Not present | `UNAMBIGUOUS_FIX` | `HIGH` | Expressible via `<BooleanConfiguration>` in WFF v4 |
| `WRONG_COLOR` | `bulb0..5` `RANGED_VALUE` & `GOAL_PROGRESS` progress arc color | `@media (colorway_mapping_id = Semantic) { ComplicationBulb arc { fill: color-d (#A8C7FA) } }` (`main.css:474`) | Uses grey `#FFCACEDA` instead of Semantic blue `#FFA8C7FA`! | `UNAMBIGUOUS_FIX` | `HIGH` | Used non-Semantic `color-c` rule instead of Semantic override |
| `WRONG_COLOR` | `bulb0..5` `MONOCHROMATIC_IMAGE`/`SMALL_IMAGE` disc color | `@media (Semantic) { #background-disc { fill: color-c; opacity: 0.2 (#33919EB5) } }` (`main.css:472-473`) | Uses `#4DAECEFF` (30% `color-d` — non-Semantic rule!) | `UNAMBIGUOUS_FIX` | `HIGH` | Wrong color AND wrong opacity for default Semantic theme |
| `WRONG_GEOMETRY` | Stacked layout clock font size & weight | `Clock text { font-size: 60 (56.25px); font-family: GoogleSansFlex-450 }` (`main.css:34,140`) | `size="48" weight="BOLD"` (8.25px too small and bold instead of medium/450!) | `UNAMBIGUOUS_FIX` | `HIGH` | Also `height=62` vs `53.4px` per line |
| `WRONG_COLOR` | Overall Semantic hex & track opacity drift | `a=#EBF1FF`, `b=#C2C6D2`, `c=#919EB5` (Semantic track `0.2` `#33919EB5`), `d=#A8C7FA` (`jac.java:328`, `main.css:478-479`) | Uses `#FFF2F8FF` (a), `#FFCACEDA` (b/disc), `#4D8A94A8` (30% track instead of 20%), `#FFAECEFF` (d) | `UNAMBIGUOUS_FIX` | `HIGH` | — |
| `WRONG_WIDGET_INTERNAL` | Missing `tintColor` on `bulb0..5` icons | `.comp-image { fill: color-d (#A8C7FA) }` (`main.css:6,476`) | `PartImage` lacks `tintColor` on `SHORT_TEXT`, `RANGED_VALUE`, `GOAL_PROGRESS` (only `MONOCHROMATIC_IMAGE` has tint) | `UNAMBIGUOUS_FIX` | `MEDIUM` | — |
| `WRONG_GEOMETRY` | Linear layout 12h clock leading zero | `Clock { Clock.format-12h: '%d' }` (`main.css:326`) — unpadded (`9:30`) | `<TimeText format="hh:mm" hourFormat="SYNC_TO_DEVICE">` (`hh` pads `09:30`) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Use conditional `h:mm` (12h) / `HH:mm` (24h) |
| `WRONG_GEOMETRY` | Day of month leading zero | `SimpleDateFormat("d")` (`RevealWatchFaceService.java:170`) — unpadded (`8`) | `[DAY_Z]` (zero-padded `08`) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Should use `[DAY]` |
| `WRONG_AMBIENT` | Date pill AOD border | Swaps `#filled-rect` for hollow `#outer-rect` (`date_text.defs:58-70`, `main.css:39-41`) | Hides date pill (`Variant alpha="0"`) in AOD | `UNAMBIGUOUS_FIX` | `MEDIUM` | Add AOD outline `<RoundRectangle>` |
| `WRONG_GEOMETRY` | Linear clock `y` position | `#horizontal-clock { y: 194 (181.9px); h: 82 (76.9px) }` (`main.css:325`) | `y="177" height="86"` (5px higher) | `UNAMBIGUOUS_FIX` | `MEDIUM` | — |
| `WRONG_GEOMETRY` | Weekday `#day` right edge | `188 + 55 = 243 → 227.8px` (`main.css:122,124`) | `x=160, w=66` → right edge `226px` (1.8px left; gap to date pill at `232` is 6px vs stock `3.75px`) | `UNAMBIGUOUS_FIX` | `MEDIUM` | — |
| `EXTRA` | Redundant `bg.png` + unused `bf_*.png` | Plain `#000000` background | `PartImage bg` (`450×450` black) + 11 unused `bf_*.png` | `UNAMBIGUOUS_FIX` | `LOW` | Dead APK assets |
| `WRONG_AMBIENT` | Clock/complication AOD font weight | Swaps to lighter font (`450→350`, `600→400`, `700→550`) (`main.css:35,38,47`) | Dims `alpha` (`190`/`220`) without lighter font weight | `UNAMBIGUOUS_FIX` | `LOW` | — |
| `MISSING` | `VISIBILITY:Dynamic` tap-to-hide/reveal complications | Tap `#tap-rect` animates 6 bulbs offscreen & enlarges clock/date/seconds (`RevealWatchFaceService.java:124-133`, `main.css:168-270,369-467`) | Complications always visible; no tap-to-toggle animation | `WFF_LIMITATION` | `HIGH` | Spec: `eventTriggerType.xsd:19-27` restricts `TAP` to `<Images>`/`<AnimatedImages>`/`<Photos>`/`<AnimationController>` (`launchElement.xsd:18-41` only launches shortcuts/apps); no tap-toggled group visibility or state variable exists in WFF v4. |
| `MISSING` | RTL day-anchor flip | `rtl_language = 1` (`main.css:126-128,339-341`) | **FIXED (N28)**: `<Condition>` on `[LANGUAGE_TEXT_DIRECTION] == 1` (`sourceType.xsd:109`) flips `#day` align `END`→`START` | `FIXED` | `LOW` | Expressible via `[LANGUAGE_TEXT_DIRECTION]`. |
| `WRONG_GEOMETRY` | Bulb `92×92` wrapper around `86×86` visual bulb | `#bulb-0..5` section is `100×100` (`93.75px`) containing `92×92` (`86.25px`) `ComplicationBulb` at `(0,0)` | `92×92` slot at `(x-3, y-3)` with inner `86×86` `BoundingOval` at `(3,3)` — matches stock `86.25px` bulb position & size | `UNSURE_KEEP` | `LOW` | Verified exact against `complication.css:4` + `reveal/main.css` |
| `CONFIG_DIFF` | Default complication providers | `0` Steps, `1` Weather, `2` Exercise, `3` HR, `4` Solar, `5` Calories (`res/jO.xml:84-176`) | All 6 slots default to `EMPTY` | `UNSURE_KEEP` | `LOW` | **Intentional per owner rule** |

---

---

### Rank 24: `create` (`bananafonts` / `BananaFontsWatchFaceService`)

#### 1. Stock Element Inventory
- **Canvas & Scale**: `section#unified-view-scaler { width: 480; height: 480; }` (`bananafonts/main.css:2`). Scale to 450px = `0.9375`.
- **Configurations** (`xml/watch_face_bananafonts`, `xml/bananafonts_colorway`, `BananaFontsWatchFaceService.java`):
  - `COLORWAYS`: `parent=xml/bananafonts_colorway` (66 options: `Semantic`, `Dynamic` + 64 palettes). **Default**: `defaultOptionIndex=1` → **`Dynamic`** (color extracted from selected AI/preset font style; `theme.css:21-26` fallback: `color-a=#DEB3D5`, `color-b=#FCEC96`, `color-c=#5A636B`, `color-d=#6E869C`).
  - `COMPLICATIONS_LAYOUT_STYLES`: 3 options (`Standard` [0 slots], `Arcs` [4 corner `ComplicationArc` slots 0–3], `Horizontal` [1 bottom `ComplicationBulb` slot 4]). **Default**: `defaultOptionIndex=0` → **`Standard`** (stacked digits, 0 slots).
  - `CustomValue` font preset (8 flavors: `canyon`, `vibrantfuzzy`, `lace`, `obsidian`, `retroscifi`, `toyinflatable`, `succulent`, `fog` + user-generated AI fonts).
- **Stacked Layout (`Standard` [default] & `Arcs`)** (`bananafonts/main.css:35-48,167-184`, `symbols/digital_clock.defs`, `symbols/date_text.defs`):
  - **NO sparkle/icon above clock on the main watchface** (only `DigitalClockContainer` + `DateTextContainer` in `stacked_layout.defs`!).
  - 4 bitmap digit images (`hour-tens`, `hour-units`, `min-tens`, `min-units`), each `159×200` anchored around `(50%, 50%)` (total `318×400` in 480px), scaled by:
    - **`Standard`**: `scale-x: 0.9; scale-y: 0.9` → each digit in 450px is **`134.2×168.8px`** (total `268.3×337.5px`, `y = 56.3..393.8`).
    - **`Arcs`**: `scale-x: 0.79; scale-y: 0.79` → each digit in 450px is **`117.8×148.1px`** (total `235.5×296.3px`, `y = 76.9..373.1`) — specifically shrunk so digits clear the 4 corner arcs!
    - 12h hours are 2-digit zero-padded (`digit_0`..`digit_1` for tens; `(hour24 % 12) == 0 ? 12`).
  - `#month-date`: `x: 24; y: 50%; width: 81; height: 48; anchor: center-left` → 450px `(22.5, 202.5, 75.9×45.0)`, right-aligned `%b` over `%e` (non-zero-padded), `color-b`, `text-transform: uppercase`, **`font-size: 32` (`30.0px`)** in Standard (`28` → `26.25px` in Arcs).
  - `#day`: `x: 100%-12; y: 50%; width: 81; height: 24; anchor: center-right` → 450px `(362.8, 213.8, 75.9×22.5)`, right-aligned `%a`, `color-b`, `text-transform: uppercase`, `font-size: 30.0px` (Standard) / `26.25px` (Arcs).
- **Horizontal Layout (`Horizontal`)** (`bananafonts/main.css:186-307`, `symbols/horizontal_layout.defs`):
  - `#horizontal-month-date`: `y: 88` (`82.5px`), centered `%b %e`, `color-a`, `text-transform: uppercase`, **`font-size: 36` (`33.75px`)**.
  - `#time-row`: 4 digits `100×180` (`93.75×168.75px`) + colon `40×120` (`37.5×112.5px`) horizontally centered at `y=50%`.
  - Bottom `ComplicationBulb` slot `4`: `(180, 332, 120×120)` → 450px `(168.8, 311.3, 112.5×112.5)`, `bulb_supported_types`, Assistant default.
- **Arc Complication Slots (`Arcs` layout — 4 corner arcs 0–3)** (`xml/watch_face_bananafonts:54-116`, `main.css:14-19`):
  - Container `width: 100%-36` = `444` → `416.25px`, `arc-width: 10` (`9.38px`), `textArc { font-size: 24; fill: #FFFFFF }` (`22.5px`), `#indicator { r: 6; fill: color-b }` (`5.6px`), `arc_supported_types` (`WEIGHTED_ELEMENTS|GOAL_PROGRESS|RANGED_VALUE|SHORT_TEXT`).

#### 2. WFF Element Inventory (`watch-faces/create/src/main/res/raw/watchface.xml`)
- **Metadata**: `CLOCK_TYPE=DIGITAL`, `PREVIEW_TIME=10:09:36`.
- **UserConfigurations**: `ListConfiguration id="layout" defaultValue="stacked"`: `stacked` ("Stacked"), `horizontal` ("Horizontal").
- **BitmapFonts**: `fur0`, `fur1`, `fur2`, `fur3` (10 digits each), `furcolon` (`:`).
- **Scene (`#FF000000`)**:
  - `[0]` `PartImage bg` (solid black).
  - `[1]` `ListConfiguration id="layout"`:
    - **`stacked`**:
      - `PartImage sparkle` (`197, 30, 56×56`, `AMBIENT alpha=0`) — **NOT in stock watchface!**
      - `createGrp1` (`AMBIENT alpha=0`): 4 `BitmapFont` digits `149×188` at `(76,48)`, `(225,48)`, `(76,236)`, `(225,236)` (unscaled `1.0`!).
      - `createGrp2` (`alpha=0, AMBIENT alpha=190`): stacked `facefont size=160 BOLD #FFFFFFFF`.
      - 3 date `PartText`s (`facefont size=22 BOLD #FFFFFFFF`, `AMBIENT alpha=180`): `[MONTH_S]` (`22, 198, 76×26`), `[DAY_Z]` (`22, 224, 76×26`), `[DAY_OF_WEEK_S]` (`352, 211, 76×26`, `START`).
    - **`horizontal`**:
      - Top date `PartText` (`125, 75, 200×30`, `facefont size=24 BOLD #FFFFFFFF`, `[MONTH_S] [DAY_Z]`, `AMBIENT alpha=180`).
      - `createGrp3` (`AMBIENT alpha=0`): 4 `BitmapFont` digits `94×169` (`size=118`) + colon `36×112` at `y=140`.
      - `createGrp4` (`alpha=0, AMBIENT alpha=190`): **STACKED** `facefont size=160` (`y=55` & `y=220`) — copy-pasted from `createGrp2`!
  - `[2..5]` 4 Arc `ComplicationSlot`s (`createArc0..3`) always present in `Scene`, `BoundingArc` `(225, 225, 414×414, thickness=22, 15..75 / 105..165 / 195..255 / 285..345)`, `defaultSystemProvider="EMPTY"`, `supportedTypes="SHORT_TEXT LONG_TEXT RANGED_VALUE"`. Uses `theme.css` fallback colors `#FFDEB3D5` (`color-a`) / `#FFFCEC96` (`color-b`), `compfont size=22 BOLD #FFFFFFFF`, `Arc thickness=10`, rating dot `r=6/9`.

#### 3. Diff Table (`create`)

| Category | Element | Stock (450px) | WFF | Classification | Severity | Notes |
|---|---|---|---|---|---|---|
| `EXTRA` | `PartImage sparkle` at `(197, 30, 56×56)` in `stacked` | Not present on watchface (`bananafonts/main.view`, `stacked_layout.defs`) | Renders 56×56 `sparkle.png` at top center (`y=30..86`, overlapping digits `y=48`!) | `UNAMBIGUOUS_FIX` | `HIGH` | Extraneous icon not in stock watchface; overlaps top of stacked hour digits |
| `WRONG_GEOMETRY` | Stacked digit scale (`createGrp1`) | `scale: 0.9` in Standard (`134.2×168.8` per digit) / `scale: 0.79` in Arcs (`117.8×148.1` per digit) (`bananafonts/main.css:168,178`) | Unscaled `1.0` (`149×188` per digit, spanning `y=48..424`, `x=76..374`) | `UNAMBIGUOUS_FIX` | `HIGH` | Because 4 corner `createArc0..3` slots are always active in WFF, unscaled `149×188` digits extend into the arc complication zone (`0.79` scale = `118×148` at `x=107/225, y=77/225` clears the arcs cleanly!) |
| `WRONG_AMBIENT` | Horizontal layout AOD clock (`createGrp4`) | Horizontal layout keeps horizontal time in AOD | `createGrp4` is a copy-paste of **stacked** `createGrp2` (`y=55` & `y=220`, `size=160`), jumping from horizontal to stacked in AOD! | `UNAMBIGUOUS_FIX` | `HIGH` | Render horizontal `HH:MM` text centered at `y=140..309` in `createGrp4` |
| `WRONG_WIDGET_INTERNAL` | `createArc0..3` missing `GOAL_PROGRESS` & `WEIGHTED_ELEMENTS` + `WeightedStroke` | `arc_supported_types`: `WEIGHTED_ELEMENTS\|GOAL_PROGRESS\|RANGED_VALUE\|SHORT_TEXT` (`xml/watch_face_bananafonts:62`) | `SHORT_TEXT LONG_TEXT RANGED_VALUE` only (missing `GOAL_PROGRESS`, `WEIGHTED_ELEMENTS`; no `WeightedStroke` color ramps; no `<Upper>`) | `UNAMBIGUOUS_FIX` | `HIGH` | Users cannot assign Steps (`GOAL_PROGRESS`) or `WEIGHTED_ELEMENTS` to any arc slot! |
| `WRONG_FONT` | Stacked & Horizontal date font sizes | Stacked: `32*0.9375=30.0px` (Standard) / `28*0.9375=26.25px` (Arcs); Horizontal: `36*0.9375=33.75px` (`bananafonts/main.css:11,172,244`) | Stacked: `size="22"`; Horizontal: `size="24"` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Horizontal date is ~10px too small (`24` vs `33.75`), stacked date 4–8px too small (`22` vs `26.25/30`) |
| `WRONG_DEFAULT` | Date format & uppercase transform (both layouts) | `%b`, `%e` (non-zero-padded), `%a`, `text-transform: uppercase` (`bananafonts/main.css:11,244`, `date_text.defs:10-20`) | `[DAY_Z]` (zero-padded) and no `<Upper>` wrapper | `UNAMBIGUOUS_FIX` | `MEDIUM` | Change `[DAY_Z]` → `[DAY]` and wrap month/weekday in `<Upper>` |
| `WRONG_COLOR` | Date color vs Arc palette mismatch | Stacked date uses `color-b` (`#FFFCEC96` in fallback), Horizontal date uses `color-a` (`#FFDEB3D5`) (`date_text.defs:10,19`, `horizontal_layout.defs:9`) | Both dates hardcoded to `#FFFFFFFF` while `createArc0..3` use fallback `#FFDEB3D5`/`#FFFCEC96` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Use consistent palette colors (`color-b` / `color-a`) or wire all elements to `ColorConfiguration` |
| `WRONG_GEOMETRY` | Stacked `#day` alignment & X position | `x: 100%-12; width: 81; anchor: center-right; text-anchor: end` → 450px `(362.8, 213.8, 75.9×22.5, END)` (`bananafonts/main.css:44-45`) | `(352, 211, 76×26, align="START")` | `UNAMBIGUOUS_FIX` | `LOW` | Alignment is `START` instead of `END` and shifted 11px inward |
| `WRONG_GEOMETRY` | `createArc0..3` `Arc` stroke width & diameter | `width: 100%-36` = `444` → `416.25px`, `arc-width: 10` → `9.38px` (`bananafonts/main.css:14,17`) | `width="414"`, `thickness="10"` (`BoundingArc thickness="22"`) | `UNAMBIGUOUS_FIX` | `LOW` | Minor 0.6–2px scaling difference |
| `WRONG_GEOMETRY` | Horizontal `BitmapFont` digit size | `100×180` → `93.75×168.75px` (`horizontal_layout.defs:24-40`) | `width="94" height="169"` but `BitmapFont size="118"` (smaller than 169 box height) | `UNAMBIGUOUS_FIX` | `LOW` | Check `size` vs glyph height (`169` matches box) |
| `CONFIG_DIFF` | Missing `ColorConfiguration` | 66 colorways (`xml/bananafonts_colorway`, default `Dynamic` + 64 palettes) | None (`UserConfigurations` only has `layout`) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Expressible via WFF v4 `ColorConfiguration` |
| `WRONG_AMBIENT` | Stacked/Horizontal date `y` in Horizontal | `y: 88` → `82.5px` (`bananafonts/main.css:242`) | `y="75"` (7.5px higher) | `UNAMBIGUOUS_FIX` | `LOW` | Minor vertical shift |
| `MISSING` | AI prompt / Font Picker manager (`BananaManager` + `PromptContainer` + 8 built-in font presets) | Tap clock → opens Font Manager (Create/Info/Back) & AI font generator (`BananaFontsWatchFaceService.java`, `banana_manager.defs`, `prompt.defs`) | Single baked bitmap digit set (`cd_0..3_*.png`) | `WFF_LIMITATION` | `HIGH` | WFF v4 cannot run interactive prompt UIs or dynamically load generated font bitmaps (though multiple static `BitmapFont` presets could be added via `ListConfiguration`) |
| `CONFIG_DIFF` | Conditional `ComplicationSlot`s per layout (`Standard` 0 slots, `Arcs` 4 arcs, `Horizontal` 1 bottom bulb slot 4) | 3 layouts with distinct active slots (`xml/watch_face_bananafonts:11-39`) | 4 corner arcs always active in both `stacked` and `horizontal`; bottom bulb slot 4 missing | `WFF_LIMITATION` | `HIGH` | WFF v4 cannot conditionally enable/disable `ComplicationSlot`s per `ListConfiguration` (note: bottom bulb could be a 5th slot, or keep 4 arcs matching `Arcs` layout) |
| `WRONG_COLOR` | `Dynamic` colorway extracted from generated font | Extracts `color-a`/`color-b` from font bitmap (`BananaFontsWatchFaceService.java:223-231`) | Static `#DEB3D5`/`#FCEC96` | `WFF_LIMITATION` | `LOW` | Dynamic runtime color extraction not available in WFF v4 |
| `WRONG_AMBIENT` | Stock ambient bitmap dimming vs vector fallback | Stock dims/renders bitmap font in AOD | Switches to `facefont` vector text in AOD (good for OLED OPR) | `WFF_LIMITATION` | `LOW` | Reasonable WFF OLED approximation |
| `WRONG_DEFAULT` | Default complication providers | Battery, Heart Rate, Weather, Steps, Assistant | `defaultSystemProvider="EMPTY"` | `UNSURE_KEEP` | `LOW` | Intentional per owner policy |
| `EXTRA` | Unused `bf_*.png` & redundant `bg.png` | None | Present in `res/drawable/` | `UNSURE_KEEP` | `LOW` | Unused resources (uses `cd_*` bitmap fonts) |

---

### Rank 25: `time_in_time` (`TimeInTimeWatchFaceService`)

#### 7.1 Stock Element Inventory
- **Canvas**: `192 × 192` (`jhm.aa(this, 0, 0, new jrp(this, 15), 254)` → `scale = 2.34375`). Background `#FF000000`.
- **Subdial (`jsu:11-13,19`, `jsv:2-5,11-14`)**:
  - Offset circular subdial (`ikv` `clock-bound`): `radius = 58.0f` (`135.94px`, **diameter `271.9px`**), offset `p.x = -33.0f` (`-77.34px` → subdial center **`x = 147.66, y = 225.0`**, bounds `[11.7, 89.1, 283.6, 360.9]`).
  - Interactive fill (`jsu:13`): `circular-frame-fill` `r=58.0f`, `color-a`, **`opacity = 0.15f`** (`alpha = 38`), hidden in ambient (`jsv:4`).
  - Ambient ring (`jsu:12`): `circularborder-frame-stroke-ambient` `r=58.0f`, `strokeWidth = 2.85f` (**`6.68px`**), `color-a`, **`opacity = 0.15f`** (`alpha = 38`, `jsv:13`!), hidden in interactive.
- **Ticks (`jrp:17` → `jsw:7`, `jaf.a,o,p,q`)**:
  - **4 tick styles**: `jaf.a` (`None`), `jaf.o` (`Numerals`, `tickstyle_timeintime_numerals`), `jaf.p` (`Dashes I`, `tickstyle_timeintime_dashes_i`), `jaf.q` (`Dashes II`, `tickstyle_timeintime_dashes_ii`).
- **Subdial Hands (`jsu:3,4,14,15,16`, `jsw:0,1,3`)**:
  - **Hour (`jsu:14`, `jsw:0,1`)**: Solid fill `w=9.0` (`21.1px`), `len=40.0` (`93.75px`), `offset=-4.59` (tail `10.8px`, tip `y=142.0px`), `r=4.59` (`10.8px`), `color-a`; switches in **ambient** to hollow `hour-hand-outline` (`stroke 1.25f` = `2.93px`, `color-a`, fill `opacity=0`).
  - **Minute (`jsu:15`, `jsw:3`)**: Line `w=2.0` (`4.7px`, round cap), `len=53.0` (`124.2px`), `offset=-1.2` (`2.8px` tail, tip `y=103.6px`), `#FFFFFF`.
  - **Second (`jsu:16,3,4`)**: Line `w=1.0` (`2.34px`, round cap), `len=54.0` (`126.6px`), `offset=-0.5` (`1.2px` tail, tip `y=99.6px`), `color-c` (`imf:94`; `#EF8FBD` for A22 Pink); center dot `r=1.2` (`diam 5.6px`), `color-c`; both hidden in ambient.
- **Complication Slots (`jrp:16`, `jsw:4-6`)**:
  - **3 standard bulb slots** (`hru.h` → `ikb`, `google_sans_bold`) arranged in an arc on the right:
    - Slot `0`: `rwf_id_timeintime_top_bulb_complication`
    - Slot `1`: `rwf_id_timeintime_center_bulb_complication`
    - Slot `2`: `rwf_id_timeintime_bottom_bulb_complication`
- **Configurations (`jrp:17`, `jsw:7`, `izd:17,18`)**:
  - `COLORWAYS`: **35 options** (`jac.b()`).
  - `TICK_STYLES`: **4 options** (`None`, `Numerals`, `Dashes I`, `Dashes II`).
  - `SECONDS`: **2 options** (`On` / `Off`).

#### 7.2 WFF Element Inventory (`watch-faces/time_in_time/src/main/res/raw/watchface.xml`)
- **Metadata**: `CLOCK_TYPE=ANALOG`, `PREVIEW_TIME=10:09:36`.
- **UserConfigurations**: **NONE** (Pink `A22`-like palette hardcoded, `None` ticks hardcoded, seconds always on).
- **Scene (`#FF000000`)**:
  - Subdial disc `x=12 y=90 w=270 h=270` (`#FF261E23`, ambient `alpha=0`).
  - `subdialAmbientRing` `x=12 y=90 w=270 h=270` (`alpha=0`, ambient **`alpha=180`**): `264×264` ellipse `stroke=6` in `#FFF48FB1`.
  - `<AnalogClock x=12 y=89 w=272 h=272>`: `HourHand` (`21×98`, baked `#FFCAED`, `y=142`, `pivotY=0.84694`, ambient `alpha=160`), `MinuteHand` (`7×141`, `y=104`, `pivotY=0.85816`, ambient `alpha=160`), `SecondHand` (`2×160` stretched from `1×160` PNG, `y=100`, `pivotY=0.78125`, `tintColor=#FFF48FB1`, ambient `alpha=0`).
  - Center dot `x=145 y=222 w=6 h=6` `#FFF48FB1`, **no ambient variant**.
  - 3 `<ComplicationSlot>`s: `0` (`x=257 y=46 102×102`), `1` (`x=311 y=175 100×100`), `2` (`x=257 y=301 102×102`), `BoundingOval`, `EMPTY` default, 8 types. Disc/track `#FF1E181C`, icon `#FFFFCAED`, text `#FFF2F2F2`; Slot `0` progress arc uses `#FFFFB6E2` while Slots `1`/`2` use `#FFFFCAED`.

#### 7.3 Diff Table (`time_in_time`)

| Category | Element | Stock (450px) | WFF | Classification | Severity | Notes |
|---|---|---|---|---|---|---|
| `CONFIG_DIFF` | `ColorConfiguration` (`COLORWAYS`) | **35 palettes** from `jac.b()` (`jrp:17` → `izd:18`) | `UserConfigurations: NONE` (Pink baked into PNGs & XML) | `UNAMBIGUOUS_FIX` | `HIGH` | Add `ColorConfiguration` and tint white hour hand, subdial, second hand, and complications dynamically. |
| `CONFIG_DIFF` | Tick styles (`TICK_STYLES`) | **4 styles**: `None`, `Numerals`, `Dashes I`, `Dashes II` (`jsw:7` → `jaf.a,o,p,q`) | Missing (`None` hardcoded; zero ticks) | `UNAMBIGUOUS_FIX` | `HIGH` | Add `ListConfiguration` for the 4 tick styles. |
| `CONFIG_DIFF` | Seconds toggle (`izd:17`) | `On` / `Off` user setting (`jaq:14`) | Missing | `UNAMBIGUOUS_FIX` | `MEDIUM` | Add `BooleanConfiguration` for second hand + center dot. |
| `WRONG_AMBIENT` | Ambient subdial ring opacity & color | `jsu:12` + `jsv:11,13`: `color-a` (`#FFCAED` for A22) at **`opacity = 0.15f` (`alpha = 38`)**, stroke `6.68px` | `alpha="180"` (**4.7× too bright!**) in `#FFF48FB1` (non-stock hex) | `UNAMBIGUOUS_FIX` | `HIGH` | Set ambient `alpha="38"` (or ~50), stroke `6.7`, and use `[CONFIGURATION.themeColor.0]`. |
| `WRONG_AMBIENT` | Hour hand ambient style | `jsw:0,1`: fill hides (`jsv:8`), hollow outline (`stroke 2.93px`, `color-a`) stays visible | Solid `#FFCAED` PNG dimmed to `alpha=160` | `UNAMBIGUOUS_FIX` | `HIGH` | Swap to hollow outline hour-hand resource in ambient. |
| `WRONG_AMBIENT` | Center dot (`x=145 y=222`) | `jsu:4` + `jsv:1` hides center dot with second hand in ambient | No `<Variant mode="AMBIENT" target="alpha" value="0"/>` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Add ambient `alpha="0"` to center dot. |
| `WRONG_COLOR` | Second hand color | `imf:94` → `iqx.l()` (`color-c` = **`#FFEF8FBD`** for `A22` Pink, `jac:174`) | `#FFF48FB1` (Material Pink 200, not stock) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Bind to `[CONFIGURATION.themeColor.2]` (`#FFEF8FBD` for A22). |
| `WRONG_GEOMETRY` | Second hand tail & width | `jsu:3`: `o=54.0` (`126.6px`), `q=-0.5` (**`1.2px` tail**, total `126.6px`), `r=1.0` (`2.34px` width) | `height=160`, `pivotY=0.78125` → **`35px` tail** (33.8px too long!); `1×160` PNG stretched to `w=2` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Trim second hand to `height=127`, `pivotY=0.99`, `width=2.5` (matches stock `1.2px` tail). |
| `WRONG_GEOMETRY` | Minute hand tail & width | `jsu:15` + `jsw:3`: `o=53.0` (`124.2px`), `c=-1.2` (**`2.8px` tail**), `d=2.0` (`4.7px` width) | `height=141`, `pivotY=0.85816` → **`20px` tail** (17px too long!), `width=7` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Trim minute hand to `width=5, height=124, pivotY=0.977`. |
| `WRONG_WIDGET_INTERNAL` | Slot 0 vs Slots 1/2 inconsistent color & arc angles | All 3 slots share identical `ikb` renderer & colorway (`color-a` `#FFCAED` progress arc, `alpha=30` track) | Slot 0 uses `#FFFFB6E2` (`startAngle=206..514`), Slot 1 `#FFFFCAED` (`210..510`), Slot 2 `#FFFFCAED` (`212..508`); text `#FFF2F2F2` vs `#FFFFFF` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Unify all 3 slots to `[CONFIGURATION.themeColor.0]` (track `alpha=30`), `#FFFFFFFF` text, and consistent `210..510` angles. |
| `WRONG_GEOMETRY` | Slot 1 diameter vs Slots 0 & 2 | Standard equal bulb slots | Slot 0 & 2 are `102×102`, Slot 1 is `100×100` (2px smaller) | `UNSURE_KEEP` | `LOW` | Visually negligible; keep or unify to `102×102`. |
| `WRONG_GEOMETRY` | Hour hand tail | `jsu:14` + `jsw:0`: `o=40.0` (`93.75px`), `c=-4.59` (`10.8px` tail) | `height=98`, `pivotY=0.84694` (`15px` tail, +4.2px) | `UNAMBIGUOUS_FIX` | `LOW` | Trim hour hand to `height=94, pivotY=0.885`. |
| `WFF_LIMITATION` | Ambient opacity transition animations | `jsu:7,8,17,18` smooth `ValueAnimator` fade between fill & stroke | Instant ambient `<Variant>` swap | `WFF_LIMITATION` | `LOW` | Inherent WFF v4 behavior. |

---

---

### Rank 26: `pacific` (`PacificWatchFaceService`)

#### 1.1 Stock Element Inventory
- **Canvas**: `192 × 192` (`jhm.aa(this, 0, 0, new jqp(this, 0), 254)` → `scale = 2.34375`). Background `#FF000000`.
- **Dial Elements (`jqp:0`, `jqr:5-13`, `jqv`)**:
  - `image-indices-id` (`R.drawable.pacific_indices`, xhdpi PNG): outer 60-tick ring, tinted with `color-a` (`a.ay`), hidden in ambient lite (`a.ao`).
  - Vector hour markers (`192×192` bounds `jqv.n`), all tinted with `color-a` (`hia.au`):
    - `vector-indices-circle-small-id` (`pacific_indices_circle_small`), `vector-indices-circle-large-id` (`pacific_indices_circle_large`).
    - `vector-indices-rect-tb-small-id` (`pacific_indices_rect_tb_small`: top triangle `y=24.4..43.5` [57.2..102.0px], bottom pill `x=91.0..102.2, y=145.9..169.3` [26.25×54.8px]) + ambient outlined counterpart `pacific_indices_rect_tb_small_ambient` (`fillAlpha=0.3`, `strokeWidth=1.5` [3.5px]).
    - `vector-indices-rect-lr-small-id` + `_ambient`, `vector-indices-rect-l-small-id` + `_ambient` (for Date layout).
  - Numerals (`jqp:2,3,6-13`, `jqv.a-j`), `color-a` (`a.az`), `Align.CENTER`:
    - Medium (`text-medium-digit-group`, `12` & `6`): `gwvariablebeta_vf_spac_0.015625_wght_450_wdth_120_ROUN_100.ttf`, size `32.0f` (**`75.0px`**); `12` bounds `RectF(69.88, 2.11, 121.96, 45.89)` → `[163.8, 4.9, 285.8, 107.6]`; `6` bounds `RectF(80.19, 132.5, 112.19, 180.5)` → `[187.9, 310.5, 262.9, 423.0]`.
    - Small (`text-small-digit-group`, `1,2,4,5,7,8,10,11`): `gwvariablebeta_vf_spac_0.015625_wght_600_wdth_125_ROUN_100.ttf`, size `26.0f` (**`60.9px`**); exact `RectF`s in `jqv.c..j`.
- **Date (`jqr:14`, `jqv.k`, `StandardDateElement`)**:
  - `date-digits` at `RectF(145.83, 87.5, 171.83, 105.0)` → `[341.8, 205.1, 402.7, 246.1]` (`60.9×41.0px`), stroke `1.5f` (`3.5px`) in `color-a`, text `#FFFFFF` size `12.0f` (`28.1px`), font `gwvariablebeta_vf_spac_0.025_wght_600_wdth_125_ROUN_0.ttf` (`wght=600, wdth=125`). Enabled only in `Date` layout (`jqs:14`).
- **Clock / Hands (`jqp:0`, `jar.j/a/e` + shadows `jar.b/f`)**:
  - **Hour (`jar.j` / `izi:19`, `jaq:3,4`)**: Solid fill `w=13.5` (`31.6px`), `len=65.0` (`152.3px`), `offset=-7.5` (tail `17.6px`, tip `y=90.2px`), `r=6.0` (`14.1px`), colored `color-a` (`izt:13`). In **ambient**, fill fades to `alpha=0` (`izt:11`) and hollow outline `hour-hand-outline` (`w=15.0` [35.2px], `stroke=1.5` [3.5px], `r=7.5`) remains.
  - **Minute (`jar.a` / `izi:18`, `jaq:1`)**: Line `w=3.5` (`8.2px`, round cap), `len=87.0` (`203.9px`), `offset=-2.0` (`4.7px` tail, tip `y=25.8px`), `#FFFFFF`.
  - **Second (`jar.e` / `jao:6,17`, `jaq:0`)**: Line `w=1.0` (`2.3px`, round cap), `len=88.0` (`206.3px`), `offset=-0.5` (`1.2px` tail, tip `y=19.9px`), `color-c` (`imf:94`), hidden in ambient (`izt:6`). Center dot `r=2.0` (`diam 9.4px`), `color-c`, hidden in ambient.
- **Complication Slots (`jqp:4`, `jqr:3,4`, `jqv.l,m`)**:
  - 2 standard bulb slots (`hru.h` → `ikb`, font `google_sans_bold`): Slot `0` (`rwf_id_pacific_left_bulb_complication`) and Slot `1` (`rwf_id_pacific_right_bulb_complication`). Enabled in `Info`/`Numerals II` layout (`jdt:20` / `jqo:8`).
  - Widget internals (`ikb`): fill disc/track `alpha=30` (`0x1E`) of `color-a`; arc stroke `4.0f` (`9.4px`); score indicator `9.0f` (`21.1px`) white w/ `2.0f` (`4.7px`) black stroke; text `#FFFFFF`; icon `color-a`.
- **Configurations (`jqp:5`, `jqr:2`, `jdt:16-20`, `izd:17,18`)**:
  - `COLORWAYS`: **35 options** (`jac.b()`, `A02..A37`).
  - `COMPLICATIONS_LAYOUT_STYLES`: **5 options**: `Markers` (`jqo:14`), `Date` (`jqs:14`), `Numerals I` (`jqu:1`), `Numerals III` (`jqq:7`), `Numerals II / Info` (`jqo:8`, 2 bulbs + 12/6 numerals + large circles).
  - `SECONDS`: **2 options** (`On` / `Off`, `izd:17` → `jaq:14`).

#### 1.2 WFF Element Inventory (`watch-faces/pacific/src/main/res/raw/watchface.xml`)
- **Metadata**: `CLOCK_TYPE=ANALOG`, `PREVIEW_TIME=10:09:36`.
- **UserConfigurations**: Only `ColorConfiguration id="themeColor"` (`defaultValue="blue"`, **4 options**: `blue`, `sage`, `pink`, `amber`). No layout config, no seconds config.
- **Scene (`#FF000000`)**:
  - 60-tick `<PartDraw>` (12 major ticks `thickness=5` in `themeColor.0`, 48 minor ticks `thickness=3` in `#FF52627D`, **no ambient variant**).
  - Markers-style dial shapes: `<PartImage resource="triangle" x=196 y=55 w=57 h=44 tintColor=themeColor.0>`, 8 `<Ellipse w=33 h=33 fill=#FF303A4A>` at 1,2,4,5,7,8,10,11, 3 `<RoundRectangle fill=themeColor.0>` pills at 6 (`30×58`), 9 (`58×30`), 3 (`58×30`) — **no ambient variants**.
  - 2 `<ComplicationSlot>`s: `slotId=0` (`x=28 y=183 w=84 h=84`) and `slotId=1` (`x=338 y=183 w=84 h=84`), `BoundingOval`, `defaultSystemProvider=EMPTY`, supporting 8 types (`SHORT_TEXT`, `LONG_TEXT`, `MONOCHROMATIC_IMAGE`, `SMALL_IMAGE`, `PHOTO_IMAGE`, `RANGED_VALUE`, `GOAL_PROGRESS`, `WEIGHTED_ELEMENTS`). Disc/track hardcoded `#1EA2C2F7`, stroke `8`, `compfont`.
  - `<AnalogClock>`: `HourHand` (`38×151`, `y=89`, `pivotY=0.90066`, `tintColor=themeColor.1`, ambient `alpha=160`), `MinuteHand` (`12×224`, `y=21`, `pivotY=0.91071`, ambient `alpha=160`), `SecondHand` (`5×241`, `y=19`, `pivotY=0.85477`, `tintColor=themeColor.2`, ambient `alpha=0`).
  - Center dot `<PartDraw x=219 y=219 w=12 h=12>` `<Fill color=themeColor.2>`, **no ambient variant**.

#### 1.3 Diff Table (`pacific`)

| Category | Element | Stock (450px) | WFF | Classification | Severity | Notes |
|---|---|---|---|---|---|---|
| `CONFIG_DIFF` | Layout styles (`COMPLICATIONS_LAYOUT_STYLES`) | 5 layouts: `Markers`, `Date` (date box at `[341.8, 205.1, 402.7, 246.1]`), `Numerals I` (12 & 6), `Numerals II / Info` (12 & 6 + large circles + 2 bulbs), `Numerals III` (1,2,4,5,7,8,10,11) (`jqr:2`, `jdt:16-20`, `jqv.a-k`) | Missing (`Markers` dial hardcoded permanently; no Date, no Numerals I/II/III) | `UNAMBIGUOUS_FIX` | `HIGH` | Add `ListConfiguration` for the 5 layouts (note: slot enable/disable per layout is WFF-limited, see below, but all visual dial/date/numeral variants are expressible). |
| `CONFIG_DIFF` | Seconds toggle (`izd:17`) | `On` / `Off` user setting (`jaq:14`) | Missing | `UNAMBIGUOUS_FIX` | `MEDIUM` | Expressible via `BooleanConfiguration` wrapping `<SecondHand>` + center dot. |
| `CONFIG_DIFF` | Colorways (`COLORWAYS`) | 35 palettes from `jac.b()` (`A02..A37`) (`izd:18`) | Only 4 options (`blue`, `sage`, `pink`, `amber`) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Expand `ColorConfiguration` with stock `jac.b()` options. |
| `WRONG_COLOR` | `pink` & `amber` palette hexes | `A21` Pink `color-c = #FFDD56E9` (`jac:173`); `A28` `#FFD88A / #FFD786 / #FFE2963D` (`jac:187`) | `pink` uses `#FFE040FB`; `amber` `#FFFFD54F / #FFF9AB78` is non-stock | `UNAMBIGUOUS_FIX` | `LOW` | Replace `pink` `.2` with `#FFDD56E9` and replace invented `amber` with stock `jac.b()` entry. |
| `WRONG_WIDGET_INTERNAL` | Complication disc & track color (Slots 0 & 1) | `ikb.X(iqx) = csi.d(color-a, 30)` — theme-colored at alpha 30 (`0x1E`) | Hardcoded `#1EA2C2F7` (always blue even on Sage/Pink/Amber) | `UNAMBIGUOUS_FIX` | `HIGH` | Put track/disc in `<PartDraw alpha="30">` with `[CONFIGURATION.themeColor.0]`. |
| `WRONG_AMBIENT` | Center dot (`x=219 y=219`) | `jaq:0` (`second-hand-center-dot`) hides with second hand in ambient | No `<Variant mode="AMBIENT" target="alpha" value="0"/>`; stays lit in ambient | `UNAMBIGUOUS_FIX` | `MEDIUM` | Add ambient `alpha="0"` to match stock and prevent orphan dot. |
| `WRONG_AMBIENT` | Dial markers & ticks | `pacific_indices_rect_tb_small_ambient.xml` switches triangle/pills to outlined `fillAlpha=0.3`, `strokeWidth=3.5px` (`1.5f`); circles & bitmap ticks dim/hide in AOD-lite | All 60 ticks, triangle, 8 dots, and 3 pills stay at full `alpha=255` solid fill in ambient | `UNAMBIGUOUS_FIX` | `HIGH` | Add outlined ambient variants for triangle/pills and dim/hide ticks in ambient. |
| `WRONG_AMBIENT` | Hour hand ambient style | `jar.j` (`jaq:3,4`, `izt:11`) hides solid fill and renders hollow `35.2px` outline (`stroke 3.5px`) in ambient | Solid `hour_hand.png` dimmed to `alpha=160` | `UNAMBIGUOUS_FIX` | `HIGH` | Add hollow ambient hour-hand resource or `<Variant>` swap (solid alpha→0, outline alpha→255). |
| `WRONG_COLOR` | Minor ticks & 8 hour dots | `pacific_indices` & `vector-indices-circle-small` tinted with `color-a` (`a.ay`, `hia.au`) | Hardcoded `#FF52627D` (ticks) & `#FF303A4A` (dots) — always blue-grey regardless of theme | `UNAMBIGUOUS_FIX` | `MEDIUM` | Tint with `[CONFIGURATION.themeColor.0]` at reduced alpha so they adapt to theme color. |
| `WRONG_GEOMETRY` | Hand widths/tails & pill width | Minute `w=8.2px`, tail `4.7px` (`izi:18`/`jaq:1`); Second `w=2.3px`, tail `1.2px`, center dot `9.4px` (`jao:17`/`jaq:0`); 6-o'clock pill `w=26.3px` (`pacific_indices_rect_tb_small_ambient.xml`) | Minute `w=12px`, tail `20px`; Second `w=5px`, tail `35px`, center dot `12px`; pill `w=30px` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Trim hand asset widths/tails to stock `jar.a`/`jar.e` proportions; pill `w=26` (`r=13`). |
| `WRONG_WIDGET_INTERNAL` | Bulb arc stroke width | `ika.a() = 4.0f` → `9.38px` (`ikb:584`) | `thickness="8"` | `UNSURE_KEEP` | `LOW` | Minor visual delta (`8px` vs `9.4px`); consistent with `84px` slot diameter. |
| `WFF_LIMITATION` | Dynamic slot visibility per layout | Slots 0 & 1 only enabled in `Info`/`Numerals II` layout; disabled in `Markers`/`Date`/`Numerals I`/`III` | Slots always exist; WFF relies on `EMPTY` default + black disc occlusion when populated | `WFF_LIMITATION` | `LOW` | WFF v4 cannot conditionally disable `ComplicationSlot` touch targets per `ListConfiguration`. |
| `WFF_LIMITATION` | Hand drop shadows | `jar.b` (`analog_hand_shadow_min`), `jar.f` (`analog_hand_shadow_sec`), `jar.n` (`analog_hand_shadow_hour`) | Not rendered as separate shadow layers | `WFF_LIMITATION` | `LOW` | Minor depth polish; WFF `<AnalogClock>` hands don't natively project dynamic drop shadows independently of baked PNGs. |

---

---

### Rank 27: `downtime` ← `downtimemode` (`DowntimeModeWatchFaceService`)

#### 2.1 Stock Element Inventory
- **Canvas**: `480×480` (`main.css:2`, scale `0.9375`). Background `#000000`.
- **Configurations** (`res/2v.xml`, `DowntimeModeWatchFaceService.java:93-105`, `jac.java:297`):
  - `COLORWAYS` (`defaultOptionIndex = 0`, 1 option in XML): `Algae` (`rwf_id_color_B41`, swatch `#699156`): `color-a = #F9FFEA`, `color-b = #C5F9C7`, `color-c = #699156`, `color-d = #F1FF9E`. (Note: `theme.css:26-31` fallback comment says "Replicating the Jade theme" `#EFF3E1 / #CADBA2 / #818B6D / #FDECA0`, which is only used if `theme = null`.)
  - `COMPLICATIONS_LAYOUT_STYLES`: 1 option `"Default"` enabling slot `0`.
- **Top Label Arc** (`main.view:12`, `main.css:4`, `DowntimeModeWatchFaceService.java:75-78`):
  - `#downtimemode-text-arc`: text set at runtime to `R.string.downtimemode_downtime_label` = `"Downtime"` → uppercase `"DOWNTIME"`.
  - `font-family: GoogleSansFlex-800_W120_R100`, `font-size: 28` (`26.25px`), `letter-spacing: 2` (`1.875px`), `r: 140` (`131.25px` → diameter `262.5px`), `x: 50%, y: 14%+25` (`92.2px` → `86.4px` in 450px), `fill: color-d (#F1FF9E)`, `opacity: 0.8` (effective RGB over black ≈ `#C1CC7E`).
- **Digital Clock** (`main.view:13-19`, `main.css:6-11`):
  - `Clock`: `Clock.format-12h: '%02d'` (ZERO-PADDED 12h hours!), `font-family: GoogleSansFlex-500_RW100`, `font-size: 140` (`131.25px`), `tnum: true`, `fill: color-d (#F1FF9E)`, `opacity: 0.8`.
  - `#hour-text`: `x: 50%-25` (`215 → 201.6px` right-aligned), `y: 60%-5` (`283 → 265.3px` baseline), `letter-spacing: -4` (`-3.75px`).
  - `#separator-text`: `x: 50%-4` (`236 → 221.25px` centered), `y: 60%-10` (`278 → 260.6px`), `text-buffer: ':'`.
  - `#minute-text`: `x: 50%+23` (`263 → 246.6px` left-aligned), `y: 60%-5`, `letter-spacing: -4`.
- **Bottom Username Arc** (`main.view:20`, `main.css:13`, `DowntimeModeWatchFaceService.java:79-85`):
  - `#username-text-arc`: runtime child username (max 10 chars, `R.string.username_text_arc`), `r: -140` (`131.25px` → dia `262.5px`), `y: 86%-25` (`387.8 → 363.6px`), `font-size: 28` (`26.25px`), `letter-spacing: 2` (`1.875px`), `text-transform: uppercase`, `font-family: GoogleSansFlex-800_W120_R100`, `fill: color-d`, `opacity: 0.8`.
- **Complication Slot** (`res/2v.xml:32-47`, `main.view:21-23`, `main.css:15-18`):
  - **Slot `0` (`complication-0`, `ComplicationLinear`)**: inside `#complication-container { w: 240; h: 40; x: 50%; y: 30%; anchor: center-middle; fill: color-d; opacity: 0.5 }` → 450px: `w=225, h=37.5`, center `(225, 135)` → `x=112.5, y=116.25`.
  - Default provider: Fitbit Steps (`OffloadableStepsComplicationDataSourceService`), `linear_supported_types` (`SHORT_TEXT|WEIGHTED_ELEMENTS|GOAL_PROGRESS|RANGED_VALUE|MONOCHROMATIC_IMAGE`).
  - Internals (`complication.css:412-462`, `main.css:18`): `font-size: 28` (`26.25px`), `text-transform: uppercase`, `#image-container { 24×24 → 22.5×22.5 }`, shows `#title` if no icon, `opacity: 0.5` on entire container.

#### 2.2 WFF Element Inventory (`watch-faces/downtime/src/main/res/raw/watchface.xml`)
- **Metadata**: `CLOCK_TYPE=DIGITAL`, `PREVIEW_TIME=10:09:36`.
- **UserConfigurations**: `ColorConfiguration id="themeColor" defaultValue="jade"` (1 option: `id="jade" displayName="Jade" colors="#FFC0CB7E"`).
- **Scene** (`#FF000000`):
  - Top `PartText` (`450×450`, AOD `alpha=220`): `TextCircular` `center=(225,225), w=296, h=296` (`r=148`), `startAngle=-45, endAngle=45`, `arcfont` (Google Sans Flex w=215, width=125) size `26` BOLD, text `"DOWNTIME"`, no `letterSpacing`.
  - Digital Clock `Condition` (`dq12` / `dq24`): 5 `PartText`s (`y=133, h=170`, `facefont` w=100 size `131` MEDIUM, AOD digits `alpha=190`, colon `alpha=220`):
    - `dq12`: hides tens digit via `dht = [HOUR_1_12] >= 10`! Positions: tens `x=27, w=92`, ones `x=116, w=92`, colon `x=207, w=34`, min-tens `x=243, w=92`, min-ones `x=323, w=92`.
    - `dq24`: shows all 5 unconditionally.
  - `ComplicationSlot` `downtime` (`x=112, y=118, w=226, h=40`, `BoundingBox`, default `EMPTY`, types `SHORT_TEXT LONG_TEXT MONOCHROMATIC_IMAGE SMALL_IMAGE PHOTO_IMAGE RANGED_VALUE GOAL_PROGRESS`): active `alpha="165"` on text & icons, **AOD `Variant alpha="220"` on text and `alpha="170"` on icons**, `compfont` size `25`/`23` BOLD, icons `20×20`, no `[COMPLICATION.TITLE]`.
  - `ComplicationSlot` `downtimeArc` (`x=25, y=25, w=400, h=400`, `BoundingArc` `center=(200,200), w=255, h=255, th=28, 152..208°`, default `EMPTY`, types `SHORT_TEXT LONG_TEXT`): `TextCircular` `w=259, h=259`, `arcfont` size `26` BOLD `letterSpacing="1.2"`, AOD `alpha=180`.
- **Fonts/Drawables**: `arcfont.ttf`, `compfont.ttf`, `facefont.ttf`; **16 unused drawable PNGs** (`bf_0..9`, `bf_colon`, `bg`, `hour_hand`, `minute_hand`, `second_hand`) unreferenced in `watchface.xml`.

#### 2.3 Diff Table (`downtime` vs `downtimemode`)

| Category | Element | Stock (450px) | WFF | Classification | Severity | Notes |
|---|---|---|---|---|---|---|
| `WRONG_GEOMETRY` | 12h clock leading zero | `Clock { Clock.format-12h: '%02d' }` (`main.css:6`) — always 2-digit hour (`01`..`12`) | `<Expression name="dht">[HOUR_1_12] >= 10</Expression>` hides tens digit for 1..9 | `UNAMBIGUOUS_FIX` | `HIGH` | Remove `dht` condition so `01..09` renders with leading zero |
| `WRONG_AMBIENT` | `downtime` slot AOD alpha inversion | Container `opacity: 0.5` (`main.css:15`), stays dim in AOD | Active `alpha="165"`, AOD `<Variant target="alpha" value="220"/>` (text) & `170` (icon) — gets **brighter** in AOD! | `UNAMBIGUOUS_FIX` | `HIGH` | Copy-paste bug from standard `220`/`170` ambient values |
| `WRONG_GEOMETRY` | Top `"DOWNTIME"` arc radius & center | `r: 140` (`131.25px` → dia `262.5px`), `y: 14%+25` (`86.4px` top) (`main.css:4`) | `center=(225,225), width=296, height=296` (`r=148px`, top `77px` — 16.75px larger radius, 9.4px higher!) | `UNAMBIGUOUS_FIX` | `HIGH` | Also missing `letterSpacing` (`letter-spacing: 2 → 1.875px` in `main.css:4`) |
| `CONFIG_DIFF` | Colorway name/ID & opacity baking | `Algae` (`rwf_id_color_B41`, `color-d = #F1FF9E` at `opacity: 0.8` → `#C1CC7E`, `res/2v.xml:16`, `jac.java:297`) | `id="jade" displayName="Jade" colors="#FFC0CB7E"` (pre-baked 0.8× `#F1FF9E`, misnamed "Jade" from `theme.css` fallback comment) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Rename to `Algae` and use `#FFF1FF9E` with `alpha="204"` (or `alpha="128"` on slot `0`) |
| `WRONG_GEOMETRY` | Colon vertical offset | `#separator-text { y: 60%-10 }` (5px = `4.7px` higher than digits at `y: 60%-5`) (`main.css:9-11`) | Colon and digits all share `y="133"` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Shift colon up ~5px (`y="128"`) |
| `WRONG_WIDGET_INTERNAL` | `downtime` slot missing `TITLE` & `WEIGHTED_ELEMENTS` | `ComplicationLinear` renders `#title` when no icon (`complication.css:454`); `linear_supported_types` includes `WEIGHTED_ELEMENTS` (`res/2v.xml:42`) | Never renders `[COMPLICATION.TITLE]`; omits `WEIGHTED_ELEMENTS`; adds `LONG_TEXT`/`SMALL_IMAGE`/`PHOTO_IMAGE` | `UNAMBIGUOUS_FIX` | `MEDIUM` | — |
| `WRONG_WIDGET_INTERNAL` | `downtime` slot icon size & uppercase | `#image-container { 24×24 → 22.5×22.5 }` (`main.css:18`); `#comp-text { text-transform: uppercase }` (`complication.css:416`) | Icon `20×20`; no uppercase transform on `[COMPLICATION.TEXT]` | `UNAMBIGUOUS_FIX` | `MEDIUM` | — |
| `WRONG_WIDGET_INTERNAL` | `downtime` slot `SHORT_TEXT` centering with icon | `ComplicationLinear #linear-content { display: flexible-width; anchor: top-middle; x: 50% }` (dynamically centers icon+text pair) (`complication.css:419`) | Hardcoded `PartImage x=71` + `PartText x=92 w=120 align=START` (off-center for short strings like `"98%"`) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Closer centering or flexible layout if possible |
| `EXTRA` | Unused drawable assets | None | 16 unused PNGs (`bf_0..9`, `bf_colon`, `bg`, `hour/minute/second_hand`) in `res/drawable/` | `UNAMBIGUOUS_FIX` | `LOW` | Dead APK assets |
| `WRONG_GEOMETRY` | Bottom `downtimeArc` diameter | `#username-text-arc { r: -140 }` (`262.5px` dia, `main.css:13`) | `TextCircular width=259 height=259` (`BoundingArc 255`) — 3.5px smaller | `UNAMBIGUOUS_FIX` | `LOW` | — |
| `MISSING` | Dynamic child username on bottom arc | `#username-text-arc` populated via `AccountManager`/Fitbit profile (`DowntimeModeWatchFaceService.java:79-85`) | Cannot read device/Fitbit child username in WFF | `WFF_LIMITATION` | `MEDIUM` | Replaced by optional `downtimeArc` complication slot |
| `EXTRA` | `downtimeArc` bottom complication slot | Stock has only 1 slot (`complication-0`); bottom is static/runtime `#username-text-arc` (`res/2v.xml:32-47`) | Extra `ComplicationSlot slotId="downtimeArc"` (defaults to `EMPTY`) | `UNSURE_KEEP` | `LOW` | Deliberate WFF substitute for missing username API |
| `WRONG_AMBIENT` | Clock/arc AOD dimming | Stock has no AOD opacity animation (`main.view` / `main.css`) | Dims digits (`190`), colon/top arc (`220`), bottom arc (`180`) | `UNSURE_KEEP` | `LOW` | WFF burn-in protection |
| `CONFIG_DIFF` | Default complication provider | Slot `0` defaults to Fitbit Steps (`res/2v.xml:35`) | Defaults to `EMPTY` | `UNSURE_KEEP` | `LOW` | **Intentional per owner rule** |

---

---

### Rank 28: `prime` (`WordClockWatchFaceService`)

#### 4.1 Stock Element Inventory
- **Canvas**: `192 × 192` (`jhm.aa(this, 0, 0, new jtn(this, 2), 254)` → `scale = 2.34375`). Background `#FF000000`.
- **Word Clock Text (`jtm`, `jto`, `jtn:0`, `jsz:19`)**:
  - Bounds: `RectF(17.0, 78.0, 175.0, 118.0)` → `[39.8, 182.8, 410.2, 276.6]` (`370.3 × 93.8px`).
  - Font: `R.font.google_sans_bold`, size `32.0f` (**`75.0px`**), `lineSpacingFactor b = 1.125f` → line step `36.0f` (**`84.375px`**).
  - Alignment & colors (`jtm:95-115, 161-205`):
    - Line 1 (Hour): `Align.LEFT`, colored with `color-a` (`paint`).
    - Line 2 (Minute tens / "Oh"): `Align.LEFT`, `#FFFFFF` (`paint2`).
    - Line 3 (Minute ones / "Clock"): `Align.RIGHT`, `#FFFFFF` (`paint3`).
    - **Vertical centering for 2-line times** (`jtm:167-168, 203`): When minute is a single word (`10..20, 30, 40, 50`), hour shifts DOWN by `+textSize/2` (`+42.2px` → `y ≈ 137`) and the single minute word draws at `b + f2` (`y ≈ 220`, `Align.RIGHT`) so the 2 lines stay centered as a pair!
    - Dynamic shrink-to-fit (`jtm:176`): automatically shrinks font size if a long word (`Seventeen`, `Twenty Three`, etc.) exceeds box width `370.3px`.
- **Complication Slot (`jsz:20`, `jtb:15`)**:
  - **1 top linear/bar slot** (`hru.g` → `ike` → `iki`, ID `0` `rwf_id_worldclock_top_linear_complication`, font `google_sans_bold`).
  - Widget internals (`iki.java`): horizontal bar supporting icon + text (`SHORT_TEXT`), progress bar (`RANGED_VALUE` / `GOAL_PROGRESS` / `WEIGHTED_ELEMENTS` with colored pill bar + indicator dot), and `MONOCHROMATIC_IMAGE`.
- **Configurations (`jtn:1`, `izd:18`)**:
  - `COLORWAYS`: **35 options** (`jac.b()`, `A02..A37`). No layout or seconds settings.

#### 4.2 WFF Element Inventory (`watch-faces/prime/src/main/res/raw/watchface.xml`)
- **Metadata**: `CLOCK_TYPE=DIGITAL`, `PREVIEW_TIME=10:09:36`.
- **UserConfigurations**: `ColorConfiguration id="themeColor"` (`defaultValue="pomelo"`, **4 options**: `pomelo` `#FFFF9891`, `spearmint` `#FF9DF8AB`, `aqua` `#FF99F3FF`, `peach` `#FFFFB891`).
- **Scene (`#FF000000`)**:
  - Hour `<Condition>` (`is24` → `g0..g23`, `is12` → `h1..h12`): `<PartText x=41 y=95 w=368 h=100>`, `align=START`, `facefont`, `size=75` (56 for `Seventeen`, `Twenty One/Two/Three`), `weight=BOLD`, `color=themeColor.0`, ambient `alpha=255`. **Fixed `y=95` always.**
  - Minute `<Condition>` (`m0..m59`):
    - 2-word minutes (`m0..m9, m21..m29, ...`): line 2 `x=41 y=178 align=START`, line 3 `x=41 y=262 align=END`, `size=75`, `#FFFFFFFF`, ambient `alpha=255`.
    - 1-word minutes (`m10..m20, m30, m40, m50`): single line `x=40 y=222 w=370 align=END`, `size=75`, `#FFFFFFFF`.
  - `<ComplicationSlot slotId=0 x=117 y=38 w=220 h=33>`: `BoundingBox`, `defaultSystemProvider=EMPTY`, `supportedTypes=SHORT_TEXT WEIGHTED_ELEMENTS GOAL_PROGRESS RANGED_VALUE MONOCHROMATIC_IMAGE`.
    - `SHORT_TEXT`: only `<PartText x=34 y=0 w=178 h=33 align=START>` (leaves `x=0..34` blank; no icon, no title).
    - `GOAL_PROGRESS`, `RANGED_VALUE`: text-only centered (`size=19`), no progress bar/icon.
    - `MONOCHROMATIC_IMAGE`: `18×18` centered.
    - **No `<Complication type="WEIGHTED_ELEMENTS">` block** despite being in `supportedTypes`.

#### 4.3 Diff Table (`prime`)

| Category | Element | Stock (450px) | WFF | Classification | Severity | Notes |
|---|---|---|---|---|---|---|
| `WRONG_GEOMETRY` | Hour Y-position on 1-word minutes | `jtm:167-168` shifts hour down by `+textSize/2` (`+42.2px` → `y ≈ 137`) when minute is 1 word (`:10..:20,:30,:40,:50`) | Hour always fixed at `y=95` while 1-word minute sits at `y=222` (127px gap vs 83px) | `UNAMBIGUOUS_FIX` | `HIGH` | Wrap hour `<PartText>` in a `<Condition>` checking 1-word minute (`([MINUTE]>=10 && [MINUTE]<=20) || [MINUTE]==30 || [MINUTE]==40 || [MINUTE]==50`) to use `y=137`. |
| `WRONG_WIDGET_INTERNAL` | Slot 0 `SHORT_TEXT` icon & title | `iki.java` renders icon + text (and title) horizontally aligned inside top linear slot | `SHORT_TEXT` has `<PartText x=34>` with **no `<PartImage>`** at `x=0..30` and no `[COMPLICATION.TITLE]` | `UNAMBIGUOUS_FIX` | `HIGH` | Add `<Condition>` rendering `[COMPLICATION.MONOCHROMATIC_IMAGE]` at `x=8..28` when present and centering text when absent. |
| `MISSING` | Slot 0 `WEIGHTED_ELEMENTS` layout | `WEIGHTED_ELEMENTS` rendered with multi-segment bar in `iki.java:134-167` | Listed in `supportedTypes` (`watchface.xml:288`), but **no `<Complication type="WEIGHTED_ELEMENTS">`** block exists (renders blank!) | `UNAMBIGUOUS_FIX` | `HIGH` | Add `<Complication type="WEIGHTED_ELEMENTS">` block (or remove from `supportedTypes`). |
| `WRONG_WIDGET_INTERNAL` | Slot 0 `RANGED_VALUE` / `GOAL_PROGRESS` visuals | `iki.java:61-190` renders horizontal rounded progress bar + indicator dot + icon/text | Renders plain centered text only (no progress bar or icon) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Add linear progress bar (`<Line>`/`<RoundRectangle>` with `Transform`) + icon in `RANGED_VALUE` & `GOAL_PROGRESS`. |
| `CONFIG_DIFF` | Colorways (`COLORWAYS`) | 35 palettes from `jac.b()` (`jtn:1` → `izd:18`) | Only 4 options (`pomelo`, `spearmint`, `aqua`, `peach`) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Expand `ColorConfiguration` to stock `jac.b()` palettes. |
| `WRONG_COLOR` | `pomelo` default hex | Closest stock `jac.b()`: `A06` `#FFA49F` / `#F8908B` (`jac:142`) or `A23` `#F99586` (`jac:176`) | `#FFFF9891` (not in `jac.b()`) | `UNAMBIGUOUS_FIX` | `LOW` | Align to exact `jac.b()` hex (e.g. `#FFA49F` or `#F99586`). |
| `WRONG_AMBIENT` | Ambient brightness / OPR | Stock dims/maintains high-contrast ambient (no explicit `alpha=255` forced over AOD-lite) | Explicit `<Variant mode="AMBIENT" target="alpha" value="255"/>` keeps full bold fill at 100% brightness | `UNSURE_KEEP` | `LOW` | Intentional for legibility, though dimming slightly (~200–220) matches other faces better. |
| `WRONG_GEOMETRY` | Slot 0 horizontal centering | Centered at `x=225` | `x=117, width=220` → center `227` (+2px off-center) | `UNAMBIGUOUS_FIX` | `LOW` | Change `x="117"` → `x="115"`. |
| `WFF_LIMITATION` | Dynamic word shrink-to-fit & localized word tables | `jtm:43-94, 176` loads localized string resources & dynamically measures/shrinks font size | WFF hardcodes English words + manual `size=56` on 4 long hours | `WFF_LIMITATION` | `MEDIUM` | WFF v4 has no text-measurement shrink-to-fit or runtime word-clock formatter. |

---

---

### Rank 29: `vista` (`ArtistWatchFaceService`)

#### 9.1 Stock Element Inventory
- **Canvas**: `192 × 192` (`jhm.aa(this, 0, 0, new ixk(this, 9), 254)` → `scale = 2.34375`). Background `#FF000000`.
- **Artwork Scenes (`ixk:9`, `ixq:7-13`, `iyr`, `iyn`)**:
  - **3 selectable animated Lottie scenes** (`Select Scene` via `COLORWAYS`, `iyn.a`):
    1. `Ocean` (`#C4E7FF`): Lottie `R.raw.ocean_all` (3716ms loop) + dedicated ambient vector `R.drawable.ocean_ambient_vector` (`192×192`).
    2. `Meadow` (`#F1E57B`): Lottie `R.raw.meadow_all` (5250ms loop) + dedicated ambient vector `R.drawable.meadow_ambient_vector`.
    3. `Desert` (`#FFDEA0`): Lottie `R.raw.desert_all` (5333ms loop) + dedicated ambient vector `R.drawable.desert_ambient_vector`.
  - **Ambient transition (`ixq:10-13`, `iyp:3-17`, `iyr.c,d`)**: In ambient, `SceneFadeScrim` (`#FF000000` full circle `r=96`) covers the Lottie scene (which hides at `opacity=0`), and ONLY the matching **`*_ambient_vector`** minimalist line-art renders!
- **Digital Time (`ArtistDigitalTimeElement`, `ixq:14,15`, `iyo`, `iyr.c,d`)**:
  - Custom bitmap digits `R.drawable.digit_0..9` + `R.drawable.digit_colon`, spacing `r = 6` (`6px` in canvas space, scaled via bitmap ratio).
  - Colon bounds `iyr.c`: `RectF(85.5, 32.92, 88.5, 60.38)` → **`[200.4, 77.2, 207.4, 141.5]`** (`7.0 × 64.4px`, center `x = 203.9` — shifted ~21px left of center `225` to balance artwork!). Digits laid out symmetrically around colon using bitmap aspect ratios.
  - Visible in both interactive and ambient (`ixl:8,9`); centered `iyr.d` (`y=172.2..275.7`, `103.5px` tall) used only for WearOS AOD-lite (`ixq:15`).
- **Complication Slots**: **0 slots in stock** (verified: `ixk:9` never calls `iirVar.a(...)`, and `/tmp/deobf-b-resources.txt` has zero `artist` complication IDs).
- **Configurations (`ixq:6,16`, `iyn.a`)**:
  - `COLORWAYS` (`Select Scene`): **3 options** (`Ocean`, `Meadow`, `Desert`).

#### 9.2 WFF Element Inventory (`watch-faces/vista/src/main/res/raw/watchface.xml`)
- **Metadata**: `CLOCK_TYPE=DIGITAL`, `PREVIEW_TIME=10:09:36`.
- **UserConfigurations**: **NONE** (Ocean hardcoded).
- **BitmapFonts**: `traced` (`bf_0..9`, `bf_colon`, all `height=62`, widths `19..45`).
- **Scene (`#FF000000`)**:
  - `<PartImage x=0 y=0 w=450 h=450><Variant mode="AMBIENT" target="alpha" value="120"/><Image resource="bg"/>` (static Ocean `bg.png`, `46241/202500` non-black pixels).
  - `<DigitalClock><TimeText format="hh:mm" hourFormat="SYNC_TO_DEVICE" align="CENTER" x=100 y=74 w=220 h=66><Variant mode="AMBIENT" target="alpha" value="190"/><BitmapFont family="traced" size="62" color="#FFFFFFFF"/></TimeText></DigitalClock>`.
- **ComplicationSlots**: 0 (matches stock!).
- **Unused assets in `res/`**: `drawable/hour_hand.png`, `drawable/minute_hand.png`, `drawable/second_hand.png`, plus duplicate `bf_0..9.png` & `bf_colon.png` in BOTH `drawable/` and `drawable-nodpi/`.

#### 9.3 Diff Table (`vista`)

| Category | Element | Stock (450px) | WFF | Classification | Severity | Notes |
|---|---|---|---|---|---|---|
| `CONFIG_DIFF` | Scene selector (`Select Scene` / `COLORWAYS`) | **3 scenes**: `Ocean` (`#C4E7FF`), `Meadow` (`#F1E57B`), `Desert` (`#FFDEA0`) (`ixq:6`, `iyn.a`) | `UserConfigurations: NONE` (only Ocean `bg.png` exists) | `UNAMBIGUOUS_FIX` | `HIGH` | Add `ListConfiguration` (or `ColorConfiguration`) with Ocean, Meadow, and Desert scene artwork + matching ambient line-art. |
| `WRONG_AMBIENT` | Ambient scene artwork | `ixq:10-13`, `iyp:4,9,17`: hides full-color scene behind black scrim and renders minimalist line-art `ocean_ambient_vector` / `meadow_ambient_vector` / `desert_ambient_vector` | Renders full-color `bg.png` at `alpha=120` (~47% opacity) | `UNAMBIGUOUS_FIX` | `HIGH` | Hide interactive `bg` (`alpha=0`) in ambient and swap in minimalist line-art ambient drawable (low OPR). |
| `WRONG_GEOMETRY` | Digital time horizontal center & 12h leading zero | `ArtistDigitalTimeElement:67-90`: 12h mode suppresses leading `0` (e.g. `1:09`, not `01:09`); colon centered at `x = 203.9` (`iyr.c`), height `64.4px` (`y = 77.2..141.5`) | `format="hh:mm"` (`hh` pads leading zero in 12h mode!), centered at `x = 210`, `y = 74..140` (`size=62`), colon `w=19px` vs stock `7px` | `UNAMBIGUOUS_FIX` | `HIGH` | Use `format="h:mm"` when `IS_24_HOUR_MODE == 0` (and `HH:mm` when `== 1`); shift box slightly left (`x=94`) to align colon at `~204`. |
| `EXTRA` | Unused analog hand PNGs & duplicate bitmap font PNGs | Digital-only watch face (`ArtistWatchFaceService`) | `res/drawable/` contains unused `hour_hand.png`, `minute_hand.png`, `second_hand.png` AND duplicates `bf_0..9.png`/`bf_colon.png` already in `res/drawable-nodpi/` | `UNAMBIGUOUS_FIX` | `LOW` | Delete dead `*_hand.png` and duplicate `drawable/bf_*.png` files. |
| `WRONG_AMBIENT` | Digital time ambient opacity | `ixl:8` keeps `ArtistDigitalTimeElement` visible at full opacity (`1.0f`) over minimalist ambient vector | Dimmed to `alpha=190` | `UNSURE_KEEP` | `LOW` | Acceptable for OLED power; keeping `alpha=220–255` once ambient vector replaces `bg.png` matches stock better. |
| `WRONG_GEOMETRY` | Bitmap font spacing (`bf_colon` width & digit gap) | `iyo.l()`: `6px` gap between digits, colon `7.0px` wide (`iyr.c`) | `bf_colon` `width=19` (absorbs side padding), `0px` inter-digit gap | `UNAMBIGUOUS_FIX` | `LOW` | Fine if padding is baked into `bf_*.png`, otherwise tune character widths to match `6px` gap. |
| `MISSING` | Complication slots check | **0 slots in stock** (`ixk:9` registers no complications) | **0 slots in WFF** | *(Match — no bug)* | `LOW` | Confirmed: unlike `pilot` (4 missing) and `pilot_bold` (3 missing), `vista` genuinely has zero complication slots in stock WCF. |
| `WFF_LIMITATION` | Animated Lottie artwork (`ocean_all`, `meadow_all`, `desert_all`) | Looping 3.7–5.3s Lottie animations (`iyr.f,g,h`) | Static `bg.png` | `WFF_LIMITATION` | `MEDIUM` | WFF v4 does not support Lottie (only frame-by-frame `<PartAnimatedImage>` / WebP sequences at higher APK size). |
| `WFF_LIMITATION` | AOD-lite centered large clock (`iyr.d`) | Separate `Artist Digital Time AOD Lite` at `y=172..276` (`103.5px` tall) | No AOD-lite concept in WFF v4 | `WFF_LIMITATION` | `LOW` | Platform-only WearOS WCF feature. |

---

### Rank 30: `modular` ← `modular` (`ModularWatchFaceService`)

#### 4.1 Stock Element Inventory
- **Canvas**: `480×480` (`main.css:2`, scale `0.9375`). Background `#000000`.
- **Configurations** (`res/e5.xml`, `ModularWatchFaceService.java:139-165`, `res/Os.xml`):
  - `COLORWAYS` (`semantic_default_colorway`, 65 options, `defaultOptionIndex = 0`):
    - Default (`[0]`, `Semantic` / `"Multicolor"`, `jac.java:328`): `color-a = #EBF1FF`, `color-b = #C2C6D2`, `color-c = #919EB5`, `color-d = #A8C7FA`.
    - `@media (colorway_mapping_id = Semantic)` (`main.css:360-376`):
      - Bulb `monochromatic-image`/`small-image` `#background-disc`: `fill: color-c; opacity: 0.2` (`#33919EB5`).
      - Bulb & Arc `ranged-value`/`goal-progress` `#background-arc`: `opacity: 0.2` (`#33919EB5`).
      - Bulb & Arc `arc` / `gradientArc`: `fill: color-d` (`#A8C7FA`).
      - Bulb & Arc `ranged-value` `#indicator`: `fill: color-a` (`#EBF1FF`).
      - Bulb `short-text .comp-image`: `fill: color-d` (`#A8C7FA`).
  - `COMPLICATIONS_LAYOUT_STYLES` (4 options, `defaultOptionIndex = 1` = `default_arcs`):
    - `0` `default` (3 large 120px bulbs: 0, 1, 2)
    - `1` `default_arcs` (**DEFAULT**: 3 medium 100px bulbs: 7, 8, 9 + 4 rim arcs: 3, 4, 5, 6)
    - `2` `linear` (split vertical clock + seconds pill + 4 linear slots: 10–13)
    - `3` `linear_arcs` (split vertical clock + seconds pill + 4 linear slots: 18–21 + 4 rim arcs: 14–17)
  - `UserStyleFlavors`: 6 flavors (`flavor_sunbeam_default_arcs`, `flavor_moonstone_default`, `flavor_celadon_linear`, `flavor_kiwi_default_arcs`, `flavor_vermillion_default`, `flavor_jade_linear_arcs`).
- **Default Layout (`1` = `default_arcs`) Elements**:
  - **Digital Clock** (`symbols/digital_clock.defs`, `main.css:56-57,217-219`):
    - `Clock #horizontal-clock`: `x: 0; y: 110; h: 152; w: 480` → 450px: `x=0, y=103.1, w=450, h=142.5`.
    - `Clock.format-12h: '%d'` (UNPADDED 12h hour!), `font-size: 140` (`131.25px`), `font-family: GoogleSansFlex-450` (AOD `GoogleSansFlex-colon-350`), `fill: color-a (#EBF1FF)`.
  - **Date Row** (`symbols/date_text.defs`, `main.css:59-63,222-231`, `ModularWatchFaceService.java:101`):
    - `#date-text-container`: `x=200, y=56, h=40, w=140` → 450px: `x=187.5, y=52.5, h=37.5`.
    - `#day` (`%a`, uppercase): `x=38.24` right-aligned (`238.24 → 223.35px` right edge), `font-family: GoogleSansFlex-600_W104_R100` (AOD `400`), `font-size: 28` (`26.25px`), `fill: color-b (#C2C6D2)`.
    - `#date` pill (`SimpleDateFormat("d")` — UNPADDED day number!): `x=46` (`246 → 230.6px`), `w=52` (`48.75px`), `h=40` (`37.5px`), `rx=8, ry=8` (`7.5px`), `fill: color-b` @ `0.3` (`#4DC2C6D2`). **In AOD**, `#filled-rect` is swapped to `#stroke-container` (`#outer-rect`, hollow 3px border outline!).
  - **Complication Slots (7 slots)**:
    - **Bulbs `7`, `8`, `9`** (`main.css:241-243`): `100×100` (`93.75×93.75px`) at `(68, 261)→(63.75, 244.7)`, `(190, 320)→(178.1, 300.0)`, `(313, 261)→(293.4, 244.7)`. Supported: `bulb_supported_types`. Defaults: `7` Fitbit Today, `8` Assistant, `9` Exercise Quick Launch.
      - Internals (`main.css:66-129,360-376`): `arc-width: 12` (`11.25px`), `font-family: GoogleSansFlex-700_RW100` (AOD `550`), `font-size: 36` (`33.75px`), `fill: color-a (#EBF1FF)`; `goal-progress` indicator black `r=4` (`3.75px`); `ranged-value` indicator `r=7.5` black + `r=6` `color-a` (`#EBF1FF`); icons `color-d (#A8C7FA)`; `Semantic` disc & bg-arc `opacity: 0.2` (`#33919EB5`).
    - **Arcs `3` (NE), `4` (SE), `5` (SW), `6` (NW)** (`main.css:72-79,131-162,370-376`): `ComplicationArc { w: 100%-31 = 449 → 420.9px }`, `arc-width: 12` (`11.25px`), `textArc { font-size: 24 → 22.5px; fill: color-a }`, `SHORT_TEXT`/`LONG_TEXT` `#arc-background { arc-width: 32 → 30px; fill: color-c; opacity: 0.3 }`, `ranged-value`/`goal-progress` `#background-arc { fill: color-c; opacity: 0.2 }`, progress `color-d (#A8C7FA)`. Supported: `WEIGHTED_ELEMENTS|GOAL_PROGRESS|RANGED_VALUE|SHORT_TEXT`. Defaults: `3` Cardio Load, `4` HR, `5` Steps, `6` Weather.

#### 4.2 WFF Element Inventory (`watch-faces/modular/src/main/res/raw/watchface.xml`)
- **Metadata**: `CLOCK_TYPE=DIGITAL`, `PREVIEW_TIME=10:09:36`.
- **UserConfigurations**: NONE.
- **Scene** (`#FF000000`):
  - `PartImage bg` (solid black `450×450`).
  - `DigitalClock`: `TimeText format="hh:mm" hourFormat="SYNC_TO_DEVICE" align="CENTER" x="1" y="100" w="450" h="143"`, `facefont` (w=90) size `131` MEDIUM `#FFEBF1FF`, AOD `alpha=190`.
  - Date pill `PartDraw` (`x=231, y=52, w=48, h=38`, `rx=8`, `#4DCCD1DD`, AOD `alpha=0`).
  - Weekday `PartText` (`x=139, y=50, w=84, h=38`, `END`, `facefont` 27 BOLD `#FFCCD1DD`, `[DAY_OF_WEEK_S]`, AOD `alpha=220`).
  - Day number `PartText` (`x=231, y=50, w=48, h=38`, `CENTER`, `facefont` 27 BOLD `#FFCCD1DD`, `[DAY_Z]`, AOD `alpha=220`).
  - 3 Bulb `ComplicationSlot`s (`bulb7` `x=61, y=242`, `bulb8` `x=175, y=297`, `bulb9` `x=290, y=242`, all `100×100` with inner `BoundingOval x=3, y=3, w=94, h=94`, default `EMPTY`): thorough conditional layouts for `SHORT_TEXT`, `LONG_TEXT`, `MONOCHROMATIC_IMAGE`, `SMALL_IMAGE`, `PHOTO_IMAGE`, `RANGED_VALUE` (min-max / rating / icon / plain + color ramps), `GOAL_PROGRESS` (proper `[GOAL_PROGRESS_VALUE/TARGET_VALUE]` + ramps + black `7.5px` dot), `WEIGHTED_ELEMENTS` (`<WeightedStroke>`). Colors: `#4D8C96AA` discs & bg-arcs, `#FFAECEFF` progress arcs & mono-image tint, `#FFEBF1FF` text & rating dot. Icons in `SHORT_TEXT`/`RANGED_VALUE`/`GOAL_PROGRESS` lack `tintColor`.
  - 4 Arc `ComplicationSlot`s (`arc0..arc3`, `x=8, y=8, w=434, h=434`, `BoundingArc 432.5×432.5 th=12`, inner `<Arc 421×421>`, default `EMPTY`, types `RANGED_VALUE SHORT_TEXT LONG_TEXT GOAL_PROGRESS`): dynamic `textLength` arc-splitting, `#4D8C96AA` bg-arcs & 30px `#arc-background`, `#FFAECEFF` progress arcs, `#FFEBF1FF` text (`compfont` 23 BOLD), `#FFB8B8B8` title, `22×22` untinted icons.
- **Fonts/Drawables**: `facefont.ttf` (w=90), `compfont.ttf` (w=200); unused `drawable-nodpi/bf_*.png`.

#### 4.3 Diff Table (`modular` vs `modular`)

| Category | Element | Stock (450px) | WFF | Classification | Severity | Notes |
|---|---|---|---|---|---|---|
| `CONFIG_DIFF` | `UserConfigurations` (`COLORWAYS`) | 65 colorways (`res/Os.xml`, default `Semantic`: `#EBF1FF/#C2C6D2/#919EB5/#A8C7FA`) | `UserConfigurations`: NONE | `UNAMBIGUOUS_FIX` | `HIGH` | Expressible via `<ColorConfiguration>` |
| `WRONG_COLOR` | Semantic palette hex & opacity drift | `b=#C2C6D2`, `c=#919EB5` (`opacity: 0.2` `#33919EB5` on Semantic discs & progress tracks; `0.3` `#4D919EB5` on `#arc-background`), `d=#A8C7FA` (`jac.java:328`, `main.css:362-375`) | Uses `#FFCCD1DD` (date), `#4D8C96AA` (30% on ALL discs & tracks), `#FFAECEFF` (arcs/mono tint) | `UNAMBIGUOUS_FIX` | `HIGH` | Discs & tracks are 50% brighter (0.3 vs 0.2) and slightly off-hue |
| `WRONG_WIDGET_INTERNAL` | Missing `tintColor` on bulb & arc icons | `.comp-image { fill: color-d (#A8C7FA) }` (`main.css:6,366`) | `PartImage` has NO `tintColor` on bulb `SHORT_TEXT`/`RANGED_VALUE`/`GOAL_PROGRESS` and ALL `arc0..3` types (only bulb `MONOCHROMATIC_IMAGE` has tint) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Icons render white/untinted instead of `color-d` |
| `WRONG_GEOMETRY` | 12h clock leading zero | `Clock { Clock.format-12h: '%d' }` (`main.css:218`) — unpadded (`9:30`) | `<TimeText format="hh:mm" hourFormat="SYNC_TO_DEVICE">` (`hh` pads `09:30`) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Use conditional `h:mm` (12h) / `HH:mm` (24h) |
| `WRONG_GEOMETRY` | Day of month leading zero | `SimpleDateFormat(getBestDateTimePattern(locale, "d"))` (`ModularWatchFaceService.java:101`) — unpadded (`8`) | `[DAY_Z]` (zero-padded `08`) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Should use `[DAY]` |
| `WRONG_AMBIENT` | Date pill AOD border | Swaps `#filled-rect` for hollow 3px `#outer-rect` (`date_text.defs:23-29`, `main.css:61-63`) | Hides date pill completely (`Variant alpha="0"`) in AOD | `UNAMBIGUOUS_FIX` | `MEDIUM` | Add AOD-only `<RoundRectangle><Stroke thickness="2.8" color="#4DC2C6D2"/></RoundRectangle>` |
| `WRONG_WIDGET_INTERNAL` | `arc0..3` missing `WEIGHTED_ELEMENTS` | `arc_supported_types = WEIGHTED_ELEMENTS|GOAL_PROGRESS|RANGED_VALUE|SHORT_TEXT` (`res/e5.xml:160`) | `supportedTypes` omits `WEIGHTED_ELEMENTS` (adds `LONG_TEXT`) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Add `<Complication type="WEIGHTED_ELEMENTS">` using `<WeightedStroke>` |
| `WRONG_GEOMETRY` | Clock position (`x`, `y`) | `x: 0; y: 110 → 103.1px; w: 480 → 450; h: 152 → 142.5` (`main.css:217`) | `x="1" y="100" width="450" height="143"` (1px right, 3px high) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Set `x="0" y="103"` |
| `WRONG_WIDGET_INTERNAL` | `arc0..3` `RANGED_VALUE` percentage vs rating indicator | `main.css:142-145` renders black+`color-a` rating dot on `ranged-value`; `goal-progress` uses small black dot `r=4` (`3.75px`) | Matches well! (Minor: `bulb` `SHORT_TEXT` disc uses `0.3` instead of `0.2`, already counted above; `arc` `title` color `#FFB8B8B8` vs stock `color-a` `#EBF1FF` from `complication.css:339`) | `UNAMBIGUOUS_FIX` | `LOW` | Change arc title color `#FFB8B8B8` → `#FFEBF1FF` |
| `EXTRA` | Redundant `bg.png` & unused `bf_*.png` | Plain `#000000` background | `PartImage bg` (`450×450` black) + 11 unused `drawable-nodpi/bf_*.png` | `UNAMBIGUOUS_FIX` | `LOW` | Dead APK assets |
| `WRONG_AMBIENT` | Clock/complication AOD font weight | Swaps to lighter font (`450→350`, `700→550`, `700→500`) (`main.css:57,60,69,76`) | Keeps same weight, dims `alpha` (`190`/`220`) | `UNAMBIGUOUS_FIX` | `LOW` | Can include AOD font or keep alpha dimming |
| `MISSING` | 3 other layouts (`default`, `linear`, `linear_arcs`) | 4 layouts with different slot sets (`res/e5.xml:18-46`) | Only default `default_arcs` implemented | `WFF_LIMITATION` | `HIGH` | Spec: `sceneElement.xsd:45` (max 8 slots; stock has 22 slot IDs across 4 layouts), `listConfigurationElement.xsd:23-39`, and `complicationSlotElement.xsd:35-56` forbid conditional slot sets in WFF v4 (`ListOption/@complicationSlotIds` is WFF v5). |
| `MISSING` | RTL day-anchor flip & locale-aware day format | `rtl_language = 1` flips `#day` anchor (`main.css:226-228`); `ModularWatchFaceService.java:118` | **FIXED (N28)**: `<Condition>` on `[LANGUAGE_TEXT_DIRECTION] == 1` (`sourceType.xsd:109`) flips `#day` align `END`→`START` | `FIXED` | `LOW` | Expressible via `[LANGUAGE_TEXT_DIRECTION]`. |
| `WRONG_GEOMETRY` | Bulb slot `100×100` padding wrapper | Visual bulb `93.75×93.75px` at `(63.75, 244.7)` etc. | Slot `100×100` at `(61, 242)` with inner `94×94` `BoundingOval` at `(3,3)` → exact visual match `(64, 245, 94×94)` | `UNSURE_KEEP` | `LOW` | Deliberate 3px bleed padding to prevent clipping indicator dots |
| `CONFIG_DIFF` | Default complication providers | `3` Cardio Load, `4` HR, `5` Steps, `6` Weather, `7` Today, `8` Assistant, `9` Exercise (`res/e5.xml:100-208`) | All 7 slots default to `EMPTY` | `UNSURE_KEEP` | `LOW` | **Intentional per owner rule** |

---

---

### Rank 31: `digital_bold` (`BoldDigitalWatchFaceService`)

#### Stock Element Inventory
- **Service / Builder:** `bolddigital/BoldDigitalWatchFaceService.java` → `jhm.aa(this, 0, 0, izd(14), 254)` → virtual canvas **`192 × 192`** (`scale = 2.34375`), `backgroundColor = #FF000000`, `watch_face_bolddigital.xml` (`res/Lw.xml`).
- **Digital Time (`BoldDigitalTimeElement`, `izd(12)`, `izr`, `izu`):**
  - Always 4 digits (`"hhmm"` in 12h WITH leading zero, `"HHmm"` in 24h), 2×2 grid:
    - `JUST_TIME` (**default**, `izr.a`, `izu.a = (18.5, 18.5, 173.5, 173.5)` → `(43.4, 43.4, 363.3×363.3)`): text size `86.0` (**`201.6px`**), no background circle (`d=false`), **interactive cut-out stroke `t = 8.0` (`18.75px`) in `#FF000000`**, **ambient hollow outline stroke `s = 2.0` (`4.69px`) in digit color `m[i]` with `#FF000000` fill**.
    - `RADIAL` (`izr.b`, `izu.b = (5, 38, 121, 154)` → `(11.7, 89.1, 271.9×271.9)`): text size `64.0` (`150.0px`), background circle filled at `20%` RGB of `m[0]`, interactive stroke `6.0` (`14.1px`) in circle color, ambient stroke `1.5` (`3.5px`).
  - Horizontal pair kerning: `-0.12 * textSize`, vertical baselines: hours at `centerY + 0.06625 * textSize`, minutes at `centerY + 0.68375 * textSize`.
  - Per-digit color order (`setColorway`): `[m[0]=c0, m[1]=c1, m[2]=c3, m[3]=c2]`.
- **Complication Slots (`izd(13)`, `watch_face_bolddigital.xml`):**
  - `Just Time` (**default idx 0**): **0 slots**.
  - `Radial` (idx 1): **3 bulb slots** (`ikb`, `google_sans_bold`):
    - Slot 0 (top): `(110, 20, 153, 63)/192` → `(257.8, 46.9, 100.8×100.8)` (default: Weather).
    - Slot 1 (center): `(132.5, 74.5, 175.5, 117.5)/192` → `(310.5, 174.6, 100.8×100.8)` (default: Date).
    - Slot 2 (bottom): `(110, 129, 153, 172)/192` → `(257.8, 302.3, 100.8×100.8)` (default: Fitbit HR).
- **Configurations (`watch_face_bolddigital.xml`, `izm.java`):**
  - `COLORWAYS`: `bolddigital_colorway` (**6 options**, `defaultOptionIndex = 0` = **`Pomelo`**):
    - `[0]` `Pomelo` (`A06`): `m = [#FFCBC9, #F99586, #FDB78F, #FFCAED]`
    - `[1]` `Melon` (`A28`): `m = [#FFEECE, #FFB94F, #FDB78F, #FFD786]`
    - `[2]` `Lime` (`A10`): `m = [#F1FFB7, #B0B692, #D0D9AA, #D8EC81]`
    - `[3]` `Spearmint` (`A16`): `m = [#B5D093, #D3FF9B, #ADF7B9, #699D87]`
    - `[4]` `Aqua` (`A33`): `m = [#99F3FF, #A2C2F7, #AEB4FF, #9DFFE8]`
    - `[5]` `Bubble Gum` (`A22`): `m = [#C2F8FF, #FFD3AB, #FFE7AB, #FFB999]`
  - `COMPLICATIONS_LAYOUT_STYLES`: **2 options** (`Just Time` [default=0], `Radial`).

#### WFF Element Inventory
- **Metadata:** `CLOCK_TYPE=DIGITAL`, `PREVIEW_TIME=10:09:36`.
- **UserConfigurations:** `ColorConfiguration id="themeColor" defaultValue="bubblegum"` (6 options with exact stock hex tuples for `Pomelo..Bubble Gum`, **but option 0 is mislabeled `id="bubblegum" displayName="Bubble Gum"` and options 1–5 are named `"A28"`, `"A10"`, `"A16"`, `"A33"`, `"A22"`**!).
- **Scene (`#FF000000`):**
  - 12h/24h `<Condition>` rendering 4 `PartText` digits (`size=204`, `weight=BLACK`, `facefont`) at `(76,53)`, `(190,52)`, `(72,190)`, `(194,194)` (`180×210`), colored `themeColor.0..3`, ambient `alpha=220`. No outline/stroke on interactive or ambient digits.
  - **ComplicationSlots:** 0 (matches stock default `Just Time`).
- **Res Assets:** Unused `bf_0.png`, `bf_0b.png`, `bf_1..9.png`, `bf_colon.png`, `bg.png`; `font/facefont.ttf`.

#### Diff Table (`digital_bold`)

| Category | Element | Stock (450px) | WFF | Classification | Severity | Notes |
|---|---|---|---|---|---|---|
| `WRONG_AMBIENT` | Ambient digit outlines (`BoldDigitalTimeElement.a`, `izt(0)`) | Hollow stroked digits (`4.69px` stroke in `m[i]`, `#FF000000` fill) | Solid filled digits dimmed to `alpha=220` | `UNAMBIGUOUS_FIX` | `HIGH` | Use `<Outline width="5" color="[CONFIGURATION.themeColor.i]"/>` with `#FF000000` fill in ambient (`Variant` / ambient layer). |
| `MISSING` | Interactive black cut-out border (`BoldDigitalTimeElement.a`) | Every digit drawn with `18.75px` (`8.0 * 2.34375`) `#FF000000` stroke behind its fill so overlapping digits cleanly cut each other out | No stroke/outline — overlapping digits bleed directly into each other | `UNAMBIGUOUS_FIX` | `HIGH` | Add `<Outline width="18" color="#FF000000"/>` (or `<OutGlow>` / layered stroke) to each `PartText` in interactive mode. |
| `CONFIG_DIFF` | `Radial` layout + 3 bulb slots (`watch_face_bolddigital.xml`) | `Just Time` (0 slots, default) + `Radial` (3 bulb slots on right + tinted clock circle on left) | `Just Time` only (0 slots) | `WFF_LIMITATION` | `HIGH` | Spec: `sceneElement.xsd:45`, `listConfigurationElement.xsd:23-39`, `complicationSlotElement.xsd:35-56` forbid conditional 0-vs-3 slot sets in WFF v4 (`ListOption/@complicationSlotIds` is WFF v5); `Just Time` matches stock default. |
| `WRONG_DEFAULT` | Colorway display names & IDs (`watch_face_bolddigital.xml`, `izm`) | `[0] Pomelo`, `[1] Melon`, `[2] Lime`, `[3] Spearmint`, `[4] Aqua`, `[5] Bubble Gum` (default `[0] Pomelo`) | `[0]` has Pomelo's colors but `id="bubblegum" displayName="Bubble Gum"`; `[1..5]` named `"A28"`, `"A10"`, `"A16"`, `"A33"`, `"A22"` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Fix IDs and display names to `Pomelo`, `Melon`, `Lime`, `Spearmint`, `Aqua`, `Bubble Gum`. |
| `WRONG_GEOMETRY` | Digit positions & kerning (`BoldDigitalTimeElement.a`) | Dynamic per-glyph kerning `-0.12 * textSize` (`textSize=201.6px`), symmetric horizontal centering | Fixed boxes `(76,53)/(190,52)` & `(72,190)/(194,194)`, `size=204px` (slightly asymmetric `y=53` vs `52`, `y=190` vs `194`, `x=76` vs `72`) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Align hour pair (`y=52`) and minute pair (`y=192`) symmetrically and use `size=202`. |
| `WRONG_GEOMETRY` | Leading `0` on `floor([HOUR_1_12]/10)` vs 12h | `"hhmm"` always pads `01..12` — WFF matches! | Matches (`floor([HOUR_1_12]/10)` prints `0` for `1..9`) | `UNSURE_KEEP` | `LOW` | Verified correct match (`BoldDigitalTimeElement` uses `"hhmm"`). |
| `EXTRA` | Unused `bf_0..9.png`, `bf_0b.png`, `bf_colon.png`, `bg.png` | None | 13 unused PNGs in `res/drawable/` | `UNAMBIGUOUS_FIX` | `LOW` | Remove unused bitmap font PNGs. |
| `MISSING` | Dynamic `BoldDigitalTimeElement` font/weight check | Check stock typeface in `izq.java` | Uses `facefont.ttf` (`weight=BLACK`) | `UNAMBIGUOUS_FIX` | `LOW` | Verify `facefont.ttf` matches `izq.java`'s `GoogleSansClock` bold/black font. |

---

---

### Rank 32: `bedtime` (`bedtimemode` / `BedtimeModeWatchFaceService`)

#### 1. Stock Element Inventory
- **Canvas & Scale**: No `#unified-view-scaler`; `#watchface-container { width: 100%; height: 100%; }` (`bedtimemode/main.css:1`). Uses `@media (width <= 450)` for 450px displays (**scale = `1.0`**; `watch_face_bedtimemode` uses `complicationScaleX/Y=480`).
- **Configurations** (`xml/watch_face_bedtimemode`):
  - `COLORWAYS`: 1 option (`rwf_id_color_B37` "Vermillion", `defaultOptionIndex=0`). Palette (`jac.java:260`, `theme.css:26-31`): `color-a=#E22B41`, `color-b=#CE3C5F`, `color-c=#DE3D5A`, **`color-d=#FA3D5F`**.
  - `COMPLICATIONS_LAYOUT_STYLES`: 1 option (`Default`, enables slot 0).
- **Top Label** (`bedtimemode/main.css:3,16,18`):
  - `#bedtime-text-arc`: `'BEDTIME'` (`text-transform: uppercase`), `font-family: GoogleSansFlex-800_W90_R100_S0.11`, **`font-size: 32`**, `r: 33%` (`148.5px` → diameter `297px`), `letter-spacing: -2`, **`fill: color-d` (`#FA3D5F`), `opacity: 0.8`** (alpha `204`).
- **Digital Clock** (`bedtimemode/main.css:5-7,15,24-27`):
  - `Clock.format-12h: '%02d'` (zero-padded in 12h & 24h).
  - At `width <= 450`: `GoogleSansFlex-800_W110_R100`, **`font-size: 120`** (140 only for `width > 450`), **`fill: color-d` (`#FA3D5F`), `opacity: 0.9`** (alpha `230`).
  - `#hour-text`: `x: 50%-25` (`200`), `text-anchor: end`, `y: 60%-5` (`265` baseline), `letter-spacing: -4`.
  - `#separator-text`: `':'`, `x: 50%-4` (`221`), `text-anchor: middle`, `y: 60%-10` (`260`).
  - `#minute-text`: `x: 50%+23` (`248`), `text-anchor: start`, `y: 60%-5` (`265`), `letter-spacing: -4`.
- **Complication Slot 0 (`#complication-0`)** (`xml/watch_face_bedtimemode:32-48`, `main.css:10-13,17,26`):
  - `ComplicationArc`, `fixedComplicationDataSource=true`, default Next Alarm (`SHORT_TEXT`), `supportedTypes="WEIGHTED_ELEMENTS|GOAL_PROGRESS|RANGED_VALUE|SHORT_TEXT"`.
  - Bounds: `(140, 330, 340, 410)` in 480px → 450px `(131.3, 309.4, w=187.5, h=75.0)`.
  - `fill: color-d` (`#FA3D5F`), `angle: 135`, `flipped: true`, `reverse: text`, `font-family: GoogleSansFlex-800_W90_R100_S0.11`, **`font-size: 32`**, `#text-content { opacity: 0.8 }` (uppercase via `complication.css:333`), `.comp-image { opacity: 0.8 }`.

#### 2. WFF Element Inventory (`watch-faces/bedtime/src/main/res/raw/watchface.xml`)
- **Metadata**: `CLOCK_TYPE=DIGITAL`, `PREVIEW_TIME=10:09:36`.
- **UserConfigurations**: `ColorConfiguration id="themeColor" defaultValue="vermillion"`: 1 option `colors="#FF96243B"`.
- **Scene (`#FF000000`)**:
  - `PartText` top arc: `TextCircular` `(225, 225, 290×290, -35..35, CW, CENTER)`, `arcfont size=26 EXTRA_BOLD`, `BEDTIME`, alpha `255` (AMBIENT `220`).
  - `DigitalClock` hour (`hh`, `END`, `11, 133, 190×170`), colon `PartText` (`206, 133, 30×170`), `DigitalClock` minute (`mm`, `START`, `247, 133, 192×170`): `facefont size=132 EXTRA_BOLD`, alpha `255` (AMBIENT `190`/`220`).
  - `ComplicationSlot slotId="bedtimeArc"` (`25, 25, 400×400`), `BoundingArc` `(200, 200, 256×256, thickness=28, 152..208)`, `defaultSystemProvider="EMPTY"`, `supportedTypes="SHORT_TEXT LONG_TEXT MONOCHROMATIC_IMAGE SMALL_IMAGE"`. `SHORT_TEXT` (`CCW 200..150` / `208..152`, `arcfont size=28`/`27 BOLD`, `alpha=204`, AMBIENT `180`, icon `20×20` at `(133,306)` `angle=26°` `alpha=204`), `LONG_TEXT`, `MONOCHROMATIC_IMAGE`, `SMALL_IMAGE`.

#### 3. Diff Table (`bedtime`)

| Category | Element | Stock (450px) | WFF | Classification | Severity | Notes |
|---|---|---|---|---|---|---|
| `WRONG_COLOR` | `themeColor` Vermillion color value | `color-d = #FFFA3D5F` (`jac.java:260`, `bedtimemode/theme.css:30`) with element opacities `0.9` (clock) / `0.8` (arcs) | `#FF96243B` (pre-dimmed to ~60% RGB) + `alpha="204"` (0.8) on complication | `UNAMBIGUOUS_FIX` | `HIGH` | `#96243B` is 40% dimmer than stock `#FA3D5F`, and the complication gets double-dimmed (`0.6 * 0.8 = 0.48`)! Set `colors="#FFFA3D5F"` and apply `alpha="230"` (clock) / `alpha="204"` (BEDTIME & complication) |
| `WRONG_FONT` | Clock digit font size | `font-size: 120` under `@media (width <= 450)` (`bedtimemode/main.css:24-25`) | `size="132"` | `UNAMBIGUOUS_FIX` | `HIGH` | 10% larger than stock 450px rule (`120px`) |
| `WRONG_FONT` | `BEDTIME` top arc font size & opacity | `font-size: 32; opacity: 0.8` (alpha `204`), `r: 33%` (diameter `297px`) (`bedtimemode/main.css:3,18`) | `size="26"`, alpha `255` (interactive), diameter `290px` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Size is 6px too small (`26` vs `32`) and missing `alpha="204"` |
| `WRONG_FONT` | Complication arc font size | `#complication-0 textArc { font-size: 32 }` (`bedtimemode/main.css:12`) | `size="28"` (with icon) / `size="27"` (no icon) | `UNAMBIGUOUS_FIX` | `MEDIUM` | 4–5px smaller than stock `32px` |
| `WRONG_WIDGET_INTERNAL` | Complication arc `supportedTypes` | `WEIGHTED_ELEMENTS\|GOAL_PROGRESS\|RANGED_VALUE\|SHORT_TEXT` (`xml/watch_face_bedtimemode:41`) | `SHORT_TEXT LONG_TEXT MONOCHROMATIC_IMAGE SMALL_IMAGE` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Missing `RANGED_VALUE`, `GOAL_PROGRESS`, `WEIGHTED_ELEMENTS`; adds unsupported `LONG_TEXT`, `MONOCHROMATIC_IMAGE`, `SMALL_IMAGE` |
| `WRONG_WIDGET_INTERNAL` | Complication text uppercase transform | `text-transform: uppercase` (`complication.css:333`) | Raw `%s` without `<Upper>` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Wrap `[COMPLICATION.TEXT]` in `<Upper>` |
| `WRONG_AMBIENT` | Colon vs Hour/Minute ambient alpha mismatch | All clock texts share `Clock text { opacity: 0.9 }` (`main.css:25`) | Hour & minute `AMBIENT alpha="190"`, colon `AMBIENT alpha="220"` | `UNAMBIGUOUS_FIX` | `LOW` | Colon stays brighter than digits in AOD |
| `WRONG_GEOMETRY` | `BEDTIME` arc letter-spacing & radius | `letter-spacing: -2; r: 33%` (diameter `297px`) (`main.css:3,18`) | No `letterSpacing`, diameter `290px` | `UNAMBIGUOUS_FIX` | `LOW` | Minor diameter (-7px) and tracking difference |
| `CONFIG_DIFF` | `fixedComplicationDataSource=true` (Next Alarm) | Locked to `NextAlarmProviderService` (`xml/watch_face_bedtimemode:34`) | User-editable slot (`defaultSystemProvider="EMPTY"`) | `WFF_LIMITATION` | `LOW` | Spec: `complicationSlotElement.xsd:55` has `isCustomizable="FALSE"`, but `defaultProviderPolicyElement.xsd:26-44` lacks system `NEXT_ALARM` and owner `EMPTY` default policy requires keeping slots editable. |
| `WRONG_DEFAULT` | Default provider policy | `NextAlarmProviderService` (`SHORT_TEXT`) | `defaultSystemProvider="EMPTY"` | `UNSURE_KEEP` | `LOW` | Intentional per owner policy |
| `EXTRA` | Unused drawables (`bg.png`, `hour/minute/second_hand.png`, `bf_*.png`) | None | Present in `res/drawable/` | `UNSURE_KEEP` | `LOW` | Unused assets |

---

---

### Rank 33: `school` ← `schoolmode` (`SchoolModeWatchFaceService`)

#### 6.1 Stock Element Inventory
- **Canvas**: `480×480` (`main.css:2`, scale `0.9375`). Background `#000000`.
- **Configurations** (`res/Ab.xml`, `SchoolModeWatchFaceService.java:99-111`, `jac.java:186`):
  - `COLORWAYS` (`defaultOptionIndex = 0`, 1 option in XML): `Melon` (`rwf_id_color_A28`, swatch `#E2963D`): `color-a = #FFD88A`, `color-b = #FFD786`, `color-c = #E2963D`, `color-d = #FFE5B2`. (Note: `theme.css:23` fallback comment says "Replicating the Marigold theme" with the exact same hexes.)
  - `COMPLICATIONS_LAYOUT_STYLES`: 1 option `"Default"` enabling slot `0`.
- **Top Label Arc** (`main.view:12`, `main.css:4`, `SchoolModeWatchFaceService.java:75-78`):
  - `#schoolmode-text-arc`: runtime string `R.string.schoolmode_school_label` = `"School"` → uppercase `"SCHOOL"`.
  - `font-family: GoogleSansFlex-1000_W95_R100` (Black, width 95), `font-size: 28` (`26.25px`), `r: 140` (`131.25px` → dia `262.5px`), `x: 50%, y: 14%+25` (`92.2 → 86.4px`), `fill: color-b (#FFD786)`, `opacity: 1`. (No `letter-spacing`!)
- **Digital Clock** (`main.view:13-19`, `main.css:6-11`):
  - `Clock`: `Clock.format-12h: '%02d'` (ZERO-PADDED 12h!), `font-family: GoogleSansFlex-1000_W110_R100` (Black, width 110), `font-size: 140` (`131.25px`), `tnum: true`, `fill: color-b (#FFD786)`, `opacity: 1`.
  - `#hour-text`: `x: 50%-25` (`201.6px` end), `y: 60%-5` (`265.3px`), `letter-spacing: -4`; `#separator-text`: `x: 50%-4` (`221.25px`), `y: 60%-10` (`260.6px`); `#minute-text`: `x: 50%+23` (`246.6px` start), `y: 60%-5`.
- **Bottom Username Arc** (`main.view:20`, `main.css:13`, `SchoolModeWatchFaceService.java:79-91`):
  - `#username-text-arc`: child username (max 10 chars), `r: -140` (`131.25px` → dia `262.5px`), `y: 86%-25` (`363.6px`), `font-size: 28` (`26.25px`), `GoogleSansFlex-1000_W95_R100`, `fill: color-b (#FFD786)`, `opacity: 1`.
- **Complication Slot** (`res/Ab.xml:32-47`, `main.view:21-23`, `main.css:15-18`):
  - **Slot `0` (`complication-0`, `ComplicationLinear`)**: `#complication-container { w: 240; h: 40; x: 50%; y: 30%; anchor: center-middle }` → 450px: `x=112.5, y=116.25, w=225, h=37.5`, `fill: color-b (#FFD786)`, `opacity: 1`.
  - Default: Fitbit Steps; `linear_supported_types` (`SHORT_TEXT|WEIGHTED_ELEMENTS|GOAL_PROGRESS|RANGED_VALUE|MONOCHROMATIC_IMAGE`); icon `24×24` (`22.5×22.5`), text `28` (`26.25px`) uppercase, supports `#title`.

#### 6.2 WFF Element Inventory (`watch-faces/school/src/main/res/raw/watchface.xml`)
- **Metadata**: `CLOCK_TYPE=DIGITAL`, `PREVIEW_TIME=10:09:36`.
- **UserConfigurations**: `ColorConfiguration id="themeColor" defaultValue="marigold"` (1 option: `id="marigold" displayName="Marigold" colors="#FFFFD786"`).
- **Scene** (`#FF000000`):
  - Top `PartText` (`450×450`, AOD `alpha=220`): `TextCircular` `center=(225,225), w=296, h=296` (`r=148`), `-35..35°`, `arcfont` (Google Sans Flex w=215, width=100) size `26` BLACK, `"SCHOOL"`.
  - Digital Clock `Condition` (`sq12` / `sq24`): 5 `PartText`s (`y=133, h=170`, `facefont` w=215 width=113, size `131` BLACK, AOD digits `190`, colon `220`):
    - `sq12`: hides tens digit via `sht = [HOUR_1_12] >= 10`! (`x=3, 104, 203, 245, 341`, widths `102, 102, 44, 102, 102`).
  - `ComplicationSlot` `school` (`x=112, y=118, w=226, h=40`, `BoundingBox`, default `EMPTY`, types `SHORT_TEXT LONG_TEXT MONOCHROMATIC_IMAGE SMALL_IMAGE PHOTO_IMAGE RANGED_VALUE GOAL_PROGRESS`): `alpha="255"` active, AOD text `220` / icon `170`, `compfont` `25`/`23` BOLD, icons `20×20`, no `[COMPLICATION.TITLE]`.
  - `ComplicationSlot` `nameArc` (`x=25, y=25, w=400, h=400`, `BoundingArc` `255×255`, `152..208°`, default `EMPTY`, types `SHORT_TEXT LONG_TEXT`): `TextCircular` `259×259`, `arcfont` `26` BOLD, AOD `alpha=180`.
- **Fonts/Drawables**: `arcfont.ttf`, `compfont.ttf`, `facefont.ttf`; **16 unused drawable PNGs** (`bf_*`, `bg`, `hour/minute/second_hand`).

#### 6.3 Diff Table (`school` vs `schoolmode`)

| Category | Element | Stock (450px) | WFF | Classification | Severity | Notes |
|---|---|---|---|---|---|---|
| `WRONG_GEOMETRY` | 12h clock leading zero | `Clock { Clock.format-12h: '%02d' }` (`main.css:6`) — always 2-digit hour (`01`..`12`) | `<Expression name="sht">[HOUR_1_12] >= 10</Expression>` hides tens digit for 1..9 | `UNAMBIGUOUS_FIX` | `HIGH` | Remove `sht` condition so `01..09` renders with leading zero |
| `WRONG_GEOMETRY` | Top `"SCHOOL"` arc radius & center | `r: 140` (`131.25px` → dia `262.5px`), `y: 14%+25` (`86.4px` top) (`main.css:4`) | `center=(225,225), width=296, height=296` (`r=148px`, top `77px` — 16.75px larger radius, 9.4px higher) | `UNAMBIGUOUS_FIX` | `HIGH` | — |
| `WRONG_GEOMETRY` | Colon vertical offset | `#separator-text { y: 60%-10 }` (`4.7px` higher than digits at `y: 60%-5`) (`main.css:9-11`) | Colon and digits all share `y="133"` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Shift colon up ~5px (`y="128"`) |
| `WRONG_WIDGET_INTERNAL` | `school` slot missing `TITLE` & `WEIGHTED_ELEMENTS` | `ComplicationLinear` renders `#title` when no icon (`complication.css:454`); `linear_supported_types` includes `WEIGHTED_ELEMENTS` (`res/Ab.xml:42`) | Never renders `[COMPLICATION.TITLE]`; omits `WEIGHTED_ELEMENTS`; adds `LONG_TEXT`/`SMALL_IMAGE`/`PHOTO_IMAGE` | `UNAMBIGUOUS_FIX` | `MEDIUM` | — |
| `WRONG_WIDGET_INTERNAL` | `school` slot icon size, uppercase & centering | Icon `24×24 → 22.5×22.5` (`main.css:18`); uppercase text (`complication.css:416`); dynamically centered (`complication.css:419`) | Icon `20×20`; no uppercase; hardcoded `x=71`/`x=92` | `UNAMBIGUOUS_FIX` | `MEDIUM` | — |
| `CONFIG_DIFF` | Colorway display name | `Melon` (`rwf_color_A28`, `res/Ab.xml:18`; `#FFD786` matches `color-b`!) | `id="marigold" displayName="Marigold"` (from `theme.css` comment) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Hex `#FFFFD786` is exact; only label differs |
| `EXTRA` | Unused drawable assets | None | 16 unused PNGs (`bf_0..9`, `bf_colon`, `bg`, `hour/minute/second_hand`) in `res/drawable/` | `UNAMBIGUOUS_FIX` | `LOW` | Dead APK assets |
| `WRONG_GEOMETRY` | Bottom `nameArc` weight & diameter | `r: -140` (`262.5px` dia), `GoogleSansFlex-1000` (BLACK) (`main.css:13`) | `TextCircular 259×259`, `weight="BOLD"` (vs `BLACK` on top arc) | `UNAMBIGUOUS_FIX` | `LOW` | — |
| `MISSING` | Dynamic child username on bottom arc | `#username-text-arc` populated via system/Fitbit profile (`SchoolModeWatchFaceService.java:79-91`) | Cannot read device/Fitbit child username in WFF | `WFF_LIMITATION` | `MEDIUM` | Replaced by optional `nameArc` complication slot |
| `EXTRA` | `nameArc` bottom complication slot | Stock has only 1 slot (`complication-0`); bottom is `#username-text-arc` (`res/Ab.xml:32-47`) | Extra `ComplicationSlot slotId="nameArc"` (defaults to `EMPTY`) | `UNSURE_KEEP` | `LOW` | Deliberate WFF substitute for missing username API |
| `WRONG_AMBIENT` | Clock/arc AOD dimming | Stock has no AOD opacity fade | Dims digits (`190`), colon/top arc (`220`), bottom arc (`180`) | `UNSURE_KEEP` | `LOW` | WFF burn-in protection |
| `CONFIG_DIFF` | Default complication provider | Slot `0` defaults to Fitbit Steps (`res/Ab.xml:35`) | Defaults to `EMPTY` | `UNSURE_KEEP` | `LOW` | **Intentional per owner rule** |

---

---

### Rank 34: `active` (`active20` / `ActiveWatchFaceService`)

#### 1. Stock Element Inventory
- **Canvas & Scale**: `section#unified-view-scaler { width: 480; height: 480; }` (`active20/main.css:2`). Scale to 450px = `0.9375`.
- **Configurations** (`xml/watch_face_active20`, `ActiveWatchFaceService.java`):
  - `COLORWAYS`: `parent=xml/semantic_default_colorway` (65 options: `Semantic` + 64 palettes from `jac.ah`). **Default**: `defaultOptionIndex=18` → **`C08` ("Peony")** (`jac.java:295`): `color-a=#FFF9FA`, `color-b=#FF7E9C`, `color-c=#A8677C`, `color-d=#C0A5FF`.
  - `COMPLICATIONS_LAYOUT_STYLES`: 4 options (`Minimal`, `Plus`, `minimal_right`, `plus_right`). **Default**: `defaultOptionIndex=1` → **`Plus`** (5 bulbs + 4 corner arcs = 9 slots).
  - `UserStyleFlavors`: 9 flavors (`Terminus Minimal`, `Ooze Plus`, `Petal Minimal`, `Campari Plus`, `Unicorn Plus`, `Meadow Minimal`, `Redeye Plus`, `Sunflower Plus`, `Jester Plus`).
- **Digital Clock** (`active20/symbols/digital_clock.defs`, `main.css:142-164`):
  - `Clock.format-12h: '%d'` (no leading zero in 12h mode; 24h default `%02d`).
  - Plus layout bounds: `(40, 190, w=236, h=100)` → 450px: `(37.5, 178.1, w=221.25, h=93.75)`.
  - Font: `GoogleSansFlex-700_RW100-colon` (interactive), `GoogleSansFlex-600_RW100-colon` (AOD), `font-size: 72` → `67.5px`, `fill: color-d` (`#C0A5FF`).
  - Interactive pill `#fill-container`: inset 3px each side (`w=230, h=94` → `215.6×88.1`), `rx=42` (`39.4px`), `#fill-rect { fill: color-b; opacity: 0.2; }` (`#33FF7E9C`). Fades to 0 in AOD.
  - AOD pill `#aod-container`: outer rect `rx=47` (`44.1px`, `fill: color-d` `#C0A5FF`), inner rect inset 4px (`height: 100%-8`, `rx=42`, `fill: #000000`) → 3.75px `#C0A5FF` outline in AOD.
- **Complication Slots (Plus default — 9 slots)** (`xml/watch_face_active20`, `main.css:42-183`, `symbols/complications.defs`):
  - **5 Bulb Slots** (`bulb_supported_types`: `WEIGHTED_ELEMENTS|GOAL_PROGRESS|RANGED_VALUE|SHORT_TEXT|MONOCHROMATIC_IMAGE|SMALL_IMAGE`):
    - Slot `0` (NW, `small`): stock `(100, 78, 96×96)` → 450px `(93.75, 73.1, 90×90)`; stock default: Fitbit Exercise Quick Launch (`MONOCHROMATIC_IMAGE`).
    - Slot `1` (NE, `medium`): stock `(220, 50, 120×120)` → 450px `(206.25, 46.9, 112.5×112.5)`; stock default: Fitbit Steps (`GOAL_PROGRESS`).
    - Slot `8` (Middle, `large`): stock `(300, 170, 140×140)` → 450px `(281.25, 159.4, 131.25×131.25)`; stock default: Fitbit Heart Rate (`RANGED_VALUE`).
    - Slot `2` (SW, `small`): stock `(100, 306, 96×96)` → 450px `(93.75, 286.9, 90×90)`; stock default: Fitbit Today (`SHORT_TEXT`).
    - Slot `3` (SE, `medium`): stock `(220, 310, 120×120)` → 450px `(206.25, 290.6, 112.5×112.5)`; stock default: Weather (`RANGED_VALUE`).
    - **Bulb internals**: `background-disc` (`fill: color-b`, `opacity: 0.2`, stays visible in AOD per `#background .anim-opacity-hide { to: 1 }`), `background-arc` (`fill: color-b`, `opacity: 0.2`), `progress-arc` (`fill: color-b` `#FF7E9C`, dims to `opacity: 0.7` in AOD per `main.css:37`), `arc-width`: small `12` (`11.25px`), med `14` (`13.13px`), large `18` (`16.88px`), `text` (`fill: color-d` `#C0A5FF` per `main.css:48`, uppercase, `GoogleSansFlex-700`/`600` AOD; font-size small `32→30px`, med `40→37.5px`, large `48→45px`), `.comp-image` (`fill: color-c` `#A8677C` per `main.css:8`; `color-d` `#C0A5FF` for `monochromatic-image`/`small-image` per `main.css:56,59`), rating `#indicator` (`fill: color-d`, r=6/7/9 → 5.6/6.6/8.4px).
  - **4 Arc Slots** (`arc_supported_types`: `WEIGHTED_ELEMENTS|GOAL_PROGRESS|RANGED_VALUE|SHORT_TEXT`):
    - Container `width: 100%-36` = `444` → `416.25px` (centered, `x=16.88`), `arc-width: 14` → `13.13px`, `start-angle: 15`, `sweep-angle: 60` per quadrant (`q4` NW 285..345, `q1` NE 15..75, `q3` SW 195..255, `q2` SE 105..165).
    - Slot `4` (NW `q4`, Fitbit AZM), Slot `5` (NE `q1`, Fitbit Calories), Slot `6` (SW `q3`, Fitbit Distance), Slot `7` (SE `q2`, Fitbit Floors).
    - **Arc internals**: `textArc { fill: color-d; font-size: 20 }` (`#C0A5FF`, `18.75px`), `#title { fill: color-b }` (`#FF7E9C`, `main.css:76`), `arc { fill: color-b }` (`#FF7E9C`, dims to `0.7` in AOD), `#background-arc { fill: color-b; opacity: 0.2 }`, `.comp-image { fill: color-c }` (`#A8677C`), `#indicator { r: 7; fill: color-d }`.

#### 2. WFF Element Inventory (`watch-faces/active/src/main/res/raw/watchface.xml`)
- **Metadata**: `CLOCK_TYPE=DIGITAL`, `PREVIEW_TIME=10:09:36`.
- **UserConfigurations**: NONE.
- **Scene (`#FF000000`)**:
  - `[0]` `PartImage bg` (450×450 solid black PNG — unused drawables `hour_hand.png`, `minute_hand.png`, `second_hand.png` also in `res/drawable`).
  - `[1]` `PartDraw` interactive pill `(40, 181, 216×88, rx=40, fill=#FF32191F, AMBIENT alpha=0)`.
  - `[2]` `Group aodPill` (`alpha=0`, `AMBIENT alpha=255`): `RoundRectangle` `(37, 178, 221×94, rx=44, stroke=#FFC1A6FF, thickness=4)`.
  - `[3..7]` 5 Bulb `ComplicationSlot`s (`slotId="0".."4"`), `defaultSystemProvider="EMPTY"`, `supportedTypes="SHORT_TEXT LONG_TEXT MONOCHROMATIC_IMAGE SMALL_IMAGE PHOTO_IMAGE RANGED_VALUE GOAL_PROGRESS WEIGHTED_ELEMENTS"`. Oval bounds match stock Plus scaled 450px `(94,73,90)`, `(206,47,113)`, `(281,159,131)`, `(94,287,90)`, `(206,291,113)`. Full multi-branch `Condition` layouts for all 8 types, including `WeightedStroke` and rating dots.
  - `[8..10]` 3 Arc `ComplicationSlot`s (`slotId="arc0"` NE 15..75, `arc2` SW 195..255, `arc3` NW 285..345), `x=10, y=10, 430×430`, `Arc width=416.0`, `thickness=13.50`, `supportedTypes="RANGED_VALUE SHORT_TEXT LONG_TEXT GOAL_PROGRESS"`. Full `textLength`-adaptive arc layouts with `WeightedStroke` and over-goal overlap arc. **SE `arc1` (105..165) absent.**
  - `[11]` `DigitalClock`: `TimeText format="hh:mm" hourFormat="SYNC_TO_DEVICE"` at `(37, 178, 221×94)`, `facefont size=68 BOLD color=#FFC1A6FF`, `AMBIENT alpha=220`.

#### 3. Diff Table (`active`)

| Category | Element | Stock (450px) | WFF | Classification | Severity | Notes |
|---|---|---|---|---|---|---|
| `WRONG_COLOR` | All 5 Bulb slots text (`#comp-text`, `#title`) | `color-d` = `#FFC0A5FF` (`active20/main.css:48`, `jac.java:295` C08 Peony) | `#FFA8647C` (and `#80A8647C`), which is `color-c` | `UNAMBIGUOUS_FIX` | `HIGH` | Bulb text is rendered in muted rose `color-c` instead of bright lavender `color-d`, noticeably hurting contrast vs stock |
| `WRONG_COLOR` | Arc slots `#title` text | `color-b` = `#FFFF7E9C` (`active20/main.css:76`) | `#FFB8B8B8` (gray) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Stock overrides `#title` to `color-b` (`#FF7E9C`); WFF used generic `#B8B8B8` (which is only `#text-min`/`#text-max` in `complication.css:361-362`) |
| `WRONG_COLOR` | Palette channel drift (`color-c`, `color-d`, pill fill) | `color-c=#FFA8677C`, `color-d=#FFC0A5FF`, pill `#33FF7E9C` (`jac.java:295`) | `#FFA8647C`, `#FFC1A6FF`, `#FF32191F` | `UNAMBIGUOUS_FIX` | `LOW` | Minor 1–3 LSB RGB drift from exact `jac.java` C08 Peony constants |
| `WRONG_DEFAULT` | Digital clock 12h leading zero | `Clock.format-12h: '%d'` (`active20/main.css:142`) — no leading zero (`9:05`) | `format="hh:mm"` (zero-pads 12h: `09:05`) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Use `<Condition>` on `[IS_24_HOUR_MODE]` (`h:mm` vs `HH:mm`) |
| `WRONG_AMBIENT` | Bulb & Arc `#progress-arc` ambient dimming | `#progress-arc .anim-opacity-hide { to: 0.7 }` (`active20/main.css:37`) → alpha `178` | No `<Variant mode="AMBIENT">` on any `PartDraw` arc (stays `255`) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Add `<Variant mode="AMBIENT" target="alpha" value="178"/>` to progress arcs |
| `WRONG_WIDGET_INTERNAL` | Bulb/Arc text uppercase transform | `#text-content { text-transform: uppercase }` (`complication.css:146,333`) | Raw `<Template>%s</Template>` without `<Upper>` | `UNAMBIGUOUS_FIX` | `MEDIUM` | Wrap `[COMPLICATION.TEXT]`/`[COMPLICATION.TITLE]` in `<Upper>` |
| `WRONG_GEOMETRY` | Med/Large Bulb & Arc stroke thickness | Med `14*0.9375=13.13`, Large `18*0.9375=16.88`, Arc `14*0.9375=13.13` (`active20/main.css:78,109,121`) | Med `14.00`, Large `17.50`, Arc `13.50` | `UNAMBIGUOUS_FIX` | `LOW` | Med/Large bulb and arc stroke widths slightly over-thick (unscaled) |
| `WRONG_WIDGET_INTERNAL` | Arc `supportedTypes` mismatch | `WEIGHTED_ELEMENTS\|GOAL_PROGRESS\|RANGED_VALUE\|SHORT_TEXT` (`xml/watch_face_active20:124`) | `RANGED_VALUE SHORT_TEXT LONG_TEXT GOAL_PROGRESS` (missing `WEIGHTED_ELEMENTS`, extra `LONG_TEXT`) | `UNAMBIGUOUS_FIX` | `MEDIUM` | Add `WEIGHTED_ELEMENTS` layout to arc slots; remove extra `LONG_TEXT` |
| `CONFIG_DIFF` | Missing `ColorConfiguration` | 65 colorways (`xml/semantic_default_colorway`, default index 18 = Peony) | None (`UserConfigurations` omitted) | `UNAMBIGUOUS_FIX` | `MEDIUM` | WFF v4 supports `ColorConfiguration` with multi-color entries (`color-a..d`) |
| `MISSING` | SE Arc slot (`arc1` / stock slot 7) | 4 corner arcs + 5 bulbs = 9 slots in `Plus` layout | 3 corner arcs + 5 bulbs = 8 slots (SE `q2` omitted) | `WFF_LIMITATION` | `HIGH` | Spec: `documents/4/sceneElement.xsd:45` enforces `<xs:element ref="ComplicationSlot" minOccurs="0" maxOccurs="8"/>`. |
| `CONFIG_DIFF` | Layout switcher (`Minimal`, `Plus`, `minimal_right`, `plus_right`) | 4 layouts enabling/repositioning 5 vs 9 slots (`xml/watch_face_active20:13-112`) | Hardcoded to default `Plus` layout | `WFF_LIMITATION` | `MEDIUM` | Spec: `sceneElement.xsd:45` (max 8), `listConfigurationElement.xsd:23-39` (no `ComplicationSlot`), and `complicationSlotElement.xsd:35-56` (no `<Transform>` to mirror Left↔Right slots); `ListOption/@complicationSlotIds` is WFF v5. |
| `WRONG_WIDGET_INTERNAL` | Bulb `split-effect-indicator-background` & `comp-two-progress-bars` | Split black gap arcs around rating dot + dual-bar sub-progress (`active20/main.css:66-70`) | Standard black circle backdrop behind rating dot; single progress arc | `WFF_LIMITATION` | `LOW` | WFF v4 lacks Wear OS extended two-progress-bar complication expressions |
| `WRONG_DEFAULT` | Default complication providers | Fitbit Exercise, Steps, HR, Today, Weather + 4 Fitbit arcs | All 8 slots use `defaultSystemProvider="EMPTY"` | `UNSURE_KEEP` | `LOW` | Intentional per owner policy (no baked default providers) |
| `EXTRA` | Bulb `supportedTypes` extra `LONG_TEXT`, `PHOTO_IMAGE` | `bulb_supported_types` has 6 types (no `LONG_TEXT`/`PHOTO_IMAGE`) | 8 types including `LONG_TEXT`, `PHOTO_IMAGE` | `UNSURE_KEEP` | `LOW` | Harmless superset, though diverges from stock schema |
| `EXTRA` | Unused `hour_hand.png`/`minute_hand.png`/`second_hand.png` & solid-black `bg.png` | Pure digital face; `#watchview { viewport-fill: black }` | Unused hand drawables in `res/drawable/`; redundant `PartImage bg` | `UNSURE_KEEP` | `LOW` | Dead assets / redundant black layer |

---

---
