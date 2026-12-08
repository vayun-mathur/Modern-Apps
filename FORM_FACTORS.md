# Form factors — app × form-factor matrix

One row per app module in `settings.gradle.kts` (libraries, `sdk/*`,
`:library:*`, `:lint-rules`, `:desktop:*` JVM shells, `communicate-dev`,
and protocol/extractor sub-modules are not apps and have no row).
`watch` includes `:watch:wear`; the 34 `:watch-faces-*` resource-only
faces are one grouped row. See *Coverage* below.

## Legend

- ✅ — available and works on that form factor today, from code evidence.
- ❌ — not available, or does not properly work on that form factor today.
- No other cell values. A phone layout that merely stretches on a
  tablet is ❌ (see Tablet definition). XR work in flight is ❌ until
  it lands (see XR note).
- **Keep this file current:** update an app's row in the same change
  that adds, removes, or changes a form factor for that app.

| App | Phone | Tablet | Watch | TV | XR | Car |
| --- | --- | --- | --- | --- | --- | --- |
| appstore | ✅ | ✅ | ✅ | ✅ | ❌ | ❌ |
| astronomy | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| auto | ✅ | ❌ | ❌ | ❌ | ❌ | ✅ |
| backup | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| calculator | ✅ | ✅ | ❌ | ❌ | ❌ | ❌ |
| calendar | ✅ | ❌ | ✅ | ❌ | ❌ | ❌ |
| camera | ✅ | ✅ | ✅ | ❌ | ❌ | ❌ |
| cast | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| cast/tv (:cast:tv) | ❌ | ❌ | ❌ | ✅ | ❌ | ❌ |
| clock | ✅ | ✅ | ✅ | ❌ | ❌ | ❌ |
| code | ✅ | ✅ | ❌ | ❌ | ❌ | ❌ |
| communicate | ✅ | ✅ | ✅ | ❌ | ❌ | ✅ |
| contacts | ✅ | ✅ | ✅ | ❌ | ❌ | ❌ |
| education | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| email | ✅ | ❌ | ✅ | ❌ | ❌ | ❌ |
| emergency | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| euicc | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| everysync | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| files | ✅ | ✅ | ❌ | ❌ | ❌ | ❌ |
| findfamily | ✅ | ✅ | ✅ | ❌ | ❌ | ❌ |
| flashcards | ✅ | ✅ | ❌ | ❌ | ❌ | ❌ |
| fooddelivery | ✅ | ✅ | ❌ | ❌ | ❌ | ❌ |
| games/arrows | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| games/chess | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| games/hub (:games:hub) | ✅ | ✅ | ❌ | ❌ | ❌ | ❌ |
| games/kart | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| games/logicgate | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| games/minesweeper | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| games/nonogram | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| games/pipes | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| games/solitaire | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| games/sudoku | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| games/unblockjam | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| games/voxels | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| games/wordmaker | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| globalesim | ✅ | ✅ | ❌ | ❌ | ❌ | ❌ |
| health | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| home | ✅ | ❌ | ❌ | ✅ | ❌ | ❌ |
| keyboard | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| launcher | ✅ | ❌ | ✅ | ✅ | ❌ | ❌ |
| logviewer | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| madeveloper | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| maps | ✅ | ✅ | ✅ | ❌ | ❌ | ✅ |
| measure | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| music | ✅ | ✅ | ✅ | ❌ | ❌ | ✅ |
| networklocation | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| news | ✅ | ✅ | ❌ | ❌ | ❌ | ❌ |
| notes | ✅ | ❌ | ✅ | ❌ | ❌ | ❌ |
| office | ✅ | ✅ | ❌ | ❌ | ❌ | ❌ |
| openassistant | ✅ | ✅ | ✅ | ❌ | ❌ | ❌ |
| parentalcontrols | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| passwords | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| pdf | ✅ | ✅ | ❌ | ❌ | ❌ | ❌ |
| photos | ✅ | ✅ | ❌ | ❌ | ❌ | ❌ |
| screentime | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| securemail | ✅ | ❌ | ✅ | ❌ | ❌ | ❌ |
| setupwizard | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| share | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| shop | ✅ | ✅ | ❌ | ❌ | ❌ | ❌ |
| speech | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| taxi | ✅ | ✅ | ❌ | ❌ | ❌ | ❌ |
| things | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| todo | ✅ | ✅ | ✅ | ❌ | ❌ | ❌ |
| translate | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| travel | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| tuner | ✅ | ✅ | ❌ | ❌ | ❌ | ❌ |
| uniflix | ✅ | ❌ | ❌ | ✅ | ❌ | ❌ |
| updater | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| vpn | ✅ | ✅ | ❌ | ❌ | ❌ | ❌ |
| watch (incl. :watch:wear) | ✅ | ❌ | ✅ | ❌ | ❌ | ❌ |
| watch-faces/* (34 faces, grouped) | ❌ | ❌ | ✅ | ❌ | ❌ | ❌ |
| weather | ✅ | ✅ | ✅ | ❌ | ❌ | ✅ |
| web | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| youpipe | ✅ | ✅ | ❌ | ✅ | ❌ | ❌ |

## Definitions

- **Phone:** the app installs and runs as a phone app (launcher entry /
  phone UI in its APK). `cast/tv` and `watch-faces/*` are not phone apps.
- **Tablet:** properly scales — adaptive/expanded layout evidence in the
  app (`TabbedPagerScaffold` expanded branch, `isExpandedWidth()` /
  `WindowSizeClass`, a `*WideLayout` two-pane layout, `w600dp` resources,
  or tablet screenshot previews). Merely running a stretched phone
  layout is ❌.
- **Watch:** a real watch experience — `FEATURE_WATCH` routing to a
  `WearMainActivity` in the single merged phone+watch APK (appstore,
  calendar, camera, clock, communicate, contacts, email, findfamily,
  launcher, maps, music, notes, openassistant, securemail, todo,
  weather), the `:watch:wear` companion for `watch`, or a WFF face.
  A Wear Tile from `:library:weartiles` alone does not make a row ✅.
- **TV:** leanback evidence — `android:banner` + `LEANBACK_LAUNCHER` /
  TV routes (`TvAppFrame`, `:library:tv`, `common-conventions-tv`).
  Casting *to* a TV (e.g. `cast`, `youpipe` via `:sdk:cast`) is not a
  TV app; the TV receiver is the separate `cast/tv` row.
- **XR:** single-APK model (same APK, `android.software.xr.api.spatial`
  `required="false"`, Full Space spatial panels via capability checks
  in Compose; emulator-verified). Approved 2026-12-08, work in flight:
  every non-game app is in scope except `watch` / `:watch:wear`,
  `keyboard`, `auto`, and `watch-faces/*`, which are out of scope;
  `games/*` XR is deferred (later). No XR version has landed yet, so
  every XR cell is ❌ today — flip a cell to ✅ in the same change that
  lands that app's XR version. (`library:xr` does not exist yet and
  no XR merge is on `origin/main` as of this file.)
- **Car:** Android Auto only — `CarAppService` / `androidx.car.app`,
  `com.google.android.gms.car.application` metadata, or a MediaBrowser/
  media service declared for Auto. Android Automotive (AAOS) is
  intentionally unsupported and is not counted. `auto` is our Android
  Auto host/projection app itself, hence ✅ (host, not a hosted app);
  its Phone cell is ✅ for its phone-side pairing/status UI.

## Notes

- `auto`: NOT a phone app by purpose (head-unit projection; verify with
  `./dhu`, not a phone screen) — Phone ✅ only for the pairing/status
  UI; Tablet ❌ (no expanded layout); Car ✅ as the Auto host.
- `cast` vs `cast/tv`: `cast` is the phone sender (TV ❌); `cast/tv`
  (`:cast:tv`) is the TV receiver (Phone/Tablet ❌, TV ✅). `home` is
  one APK that is the TV hub on TV and the hub controller on phone.
- `launcher` is one APK routing phone / TV (UiMode) / watch
  (`WearMainActivity`); Tablet ❌ — no expanded/wide layout evidence.
- `games/hub` Tablet ✅ via `TabbedPagerScaffold`; its TV controller-pad
  screen (`:sdk:controller`) is not a leanback TV app, so TV ❌. Other
  games have no adaptive tablet layout evidence, so Tablet ❌.
- Car ✅ evidence: `music` (`MusicCarAppService`, MEDIA), `weather`
  (`WeatherCarAppService`), `communicate` (`CommunicateCarAppService`),
  `maps` (`MapsCarAppService`, NAVIGATION/POI) — each declares
  `com.google.android.gms.car.application` / `androidx.car.app` in its
  manifest. No other app (incl. `youpipe`) declares Auto support.
- Surprises found while compiling this: `globalesim` and `uniflix` are
  in `settings.gradle.kts` but missing from the root `AGENTS.md` app
  index line; `.llms/repo-map.md` referenced by `AGENTS.md` does not
  exist in this checkout; `youpipe` and `uniflix` are full TV apps
  (separate `TvMainActivity`, banner) in the same APK as phone.

## Out of scope / intentional

- Android Automotive (AAOS): intentionally unsupported (Car = Auto).
- XR: `watch` / `:watch:wear`, `keyboard`, `auto`, `watch-faces/*` out
  of scope; `games/*` XR deferred to later.
- `watch-faces/*`: Watch Face Format faces run only on a watch.

## Coverage

Rows are generated from `settings.gradle.kts` `include(...)` entries
with `common-conventions-app` / `common-conventions-wear`, minus
libraries/SDK/desktop/protocol/extractor modules. Deliberate
groupings: `watch` + `:watch:wear` (one app, two APKs, shared
`applicationId`) as one row; all 34 `:watch-faces-*` as one row;
`cast/tv` (`:cast:tv`) as its own row (distinct TV-only app).
Excluded as non-apps: `:library:*`, `:sdk:*`, `:lint-rules`,
`:desktop:notes`, `:desktop:passwords`, `:communicate-dev` (library),
`:youpipe:extractor`, `:cast:protocol`, `:home:protocol`,
`:auto:protocol` (libraries), and conditional `:personal:*` (absent).
