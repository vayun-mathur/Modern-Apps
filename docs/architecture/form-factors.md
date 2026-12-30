# Form factors — app × form-factor matrix

One row per app module in `settings.gradle.kts` (libraries, `sdk/*`,
`:library:*`, `:lint-rules`, `:desktop:*` JVM shells, `communicate-dev`,
and protocol/extractor sub-modules are not apps and have no row).
`watch` includes `:watch:wear`; the 34 `:watch-faces-*` resource-only
faces are one grouped row. See *Coverage* below.

## Legend

- ✅ = available and works today
- 🚧 = not yet implemented, but planned/committed/intended (work agreed or clearly in the product direction)
- ❌ = not planned (no intent; form factor doesn't apply or was explicitly excluded)
- Cells contain only one of these three emojis. A phone layout that
  merely stretches on a tablet does not count as ✅ (see Tablet
  definition).
- **Keep this file current:** update an app's row in the same change
  that adds, removes, or changes a form factor for that app.

| App | Phone | Tablet | Watch | TV | XR | Car |
| --- | --- | --- | --- | --- | --- | --- |
| appstore | ✅ | ✅ | ✅ | ✅ | ✅ | ❌ |
| astronomy | ✅ | 🚧 | ❌ | ❌ | ✅ | ❌ |
| auto | ✅ | ❌ | ❌ | ❌ | ❌ | ✅ |
| backup | ✅ | 🚧 | ❌ | ❌ | ✅ | ❌ |
| calculator | ✅ | ✅ | 🚧 | ❌ | ✅ | ❌ |
| calendar | ✅ | 🚧 | ✅ | ❌ | ✅ | ❌ |
| camera | ✅ | ✅ | ✅ | ❌ | ✅ | ❌ |
| cast | ✅ | 🚧 | ❌ | ❌ | ✅ | ❌ |
| cast/tv (:cast:tv) | ❌ | ❌ | ❌ | ✅ | ✅ | ❌ |
| clock | ✅ | ✅ | ✅ | ❌ | ✅ | ❌ |
| code | ✅ | ✅ | ❌ | ❌ | ✅ | ❌ |
| communicate | ✅ | ✅ | ✅ | ❌ | ✅ | ✅ |
| contacts | ✅ | ✅ | ✅ | ❌ | ✅ | ❌ |
| education | ✅ | 🚧 | ❌ | ❌ | ✅ | ❌ |
| email | ✅ | 🚧 | ✅ | ❌ | ✅ | ❌ |
| emergency | ✅ | ❌ | 🚧 | ❌ | ✅ | ❌ |
| euicc | ✅ | 🚧 | ❌ | ❌ | ✅ | ❌ |
| everysync | ✅ | 🚧 | ❌ | ❌ | ✅ | ❌ |
| files | ✅ | ✅ | ❌ | ❌ | ✅ | ❌ |
| findfamily | ✅ | ✅ | ✅ | ❌ | ✅ | 🚧 |
| flashcards | ✅ | ✅ | 🚧 | ❌ | ✅ | ❌ |
| fooddelivery | ✅ | ✅ | 🚧 | ❌ | ✅ | ❌ |
| games/arrows | ✅ | 🚧 | ❌ | ❌ | 🚧 | ❌ |
| games/chess | ✅ | 🚧 | ❌ | ❌ | 🚧 | ❌ |
| games/hub (:games:hub) | ✅ | ✅ | ❌ | ❌ | 🚧 | ❌ |
| games/kart | ✅ | 🚧 | ❌ | ❌ | 🚧 | ❌ |
| games/logicgate | ✅ | 🚧 | ❌ | ❌ | 🚧 | ❌ |
| games/minesweeper | ✅ | 🚧 | ❌ | ❌ | 🚧 | ❌ |
| games/nonogram | ✅ | 🚧 | ❌ | ❌ | 🚧 | ❌ |
| games/pipes | ✅ | 🚧 | ❌ | ❌ | 🚧 | ❌ |
| games/solitaire | ✅ | 🚧 | ❌ | ❌ | 🚧 | ❌ |
| games/sudoku | ✅ | 🚧 | ❌ | ❌ | 🚧 | ❌ |
| games/unblockjam | ✅ | 🚧 | ❌ | ❌ | 🚧 | ❌ |
| games/voxels | ✅ | 🚧 | ❌ | ❌ | 🚧 | ❌ |
| games/wordmaker | ✅ | 🚧 | ❌ | ❌ | 🚧 | ❌ |
| globalesim | ✅ | ✅ | ❌ | ❌ | ✅ | ❌ |
| health | ✅ | 🚧 | ❌ | ❌ | ✅ | ❌ |
| home | ✅ | 🚧 | 🚧 | ✅ | ✅ | ❌ |
| keyboard | ✅ | 🚧 | ❌ | ❌ | ❌ | ❌ |
| launcher | ✅ | 🚧 | ✅ | ✅ | ✅ | ❌ |
| logviewer | ✅ | 🚧 | ❌ | ❌ | ✅ | ❌ |
| maps | ✅ | ✅ | ✅ | ❌ | ✅ | ✅ |
| measure | ✅ | 🚧 | ❌ | ❌ | ✅ | ❌ |
| music | ✅ | ✅ | ✅ | ❌ | ✅ | ✅ |
| networklocation | ✅ | 🚧 | ❌ | ❌ | ✅ | ❌ |
| news | ✅ | ✅ | 🚧 | ❌ | ✅ | ❌ |
| notes | ✅ | 🚧 | ✅ | ❌ | ✅ | ❌ |
| office | ✅ | ✅ | ❌ | ❌ | ✅ | ❌ |
| openassistant | ✅ | ✅ | ✅ | ❌ | ✅ | 🚧 |
| parentalcontrols | ✅ | 🚧 | ❌ | ❌ | ✅ | ❌ |
| passwords | ✅ | 🚧 | ❌ | ❌ | ✅ | ❌ |
| pdf | ✅ | ✅ | ❌ | ❌ | ✅ | ❌ |
| photos | ✅ | ✅ | ❌ | 🚧 | ✅ | ❌ |
| remote | ✅ | ❌ | ❌ | ❌ | ❌ | ❌ |
| rewind | ✅ | 🚧 | ✅ | ❌ | ✅ | ❌ |
| screentime | ✅ | 🚧 | ❌ | ❌ | ✅ | ❌ |
| securemail | ✅ | 🚧 | ✅ | ❌ | ✅ | ❌ |
| setupwizard | ✅ | 🚧 | ❌ | ❌ | ✅ | ❌ |
| share | ✅ | 🚧 | ❌ | ❌ | ✅ | ❌ |
| shop | ✅ | ✅ | 🚧 | ❌ | ✅ | ❌ |
| speech | ✅ | 🚧 | ❌ | ❌ | ✅ | ❌ |
| taxi | ✅ | ✅ | 🚧 | ❌ | ✅ | 🚧 |
| things | ✅ | 🚧 | ❌ | ❌ | ✅ | ❌ |
| todo | ✅ | ✅ | ✅ | ❌ | ✅ | ❌ |
| translate | ✅ | 🚧 | 🚧 | ❌ | ✅ | ❌ |
| travel | ✅ | 🚧 | 🚧 | ❌ | ✅ | ❌ |
| tuner | ✅ | ✅ | ❌ | ❌ | ✅ | ❌ |
| uniflix | ✅ | 🚧 | ❌ | ✅ | ✅ | ❌ |
| updater | ✅ | 🚧 | ❌ | ❌ | ✅ | ❌ |
| vpn | ✅ | ✅ | 🚧 | ❌ | ✅ | ❌ |
| watch (incl. :watch:wear) | ✅ | ❌ | ✅ | ❌ | ❌ | ❌ |
| watch-faces/* (34 faces, grouped) | ❌ | ❌ | ✅ | ❌ | ❌ | ❌ |
| weather | ✅ | ✅ | ✅ | 🚧 | ✅ | ✅ |
| web | ✅ | 🚧 | ❌ | ❌ | ✅ | ❌ |
| youpipe | ✅ | ✅ | ❌ | ✅ | ✅ | ❌ |

## Definitions

- **Phone:** the app installs and runs as a phone app (launcher entry /
  phone UI in its APK). `cast/tv` and `watch-faces/*` are not phone apps.
- **Tablet:** properly scales — adaptive/expanded layout evidence in the
  app (`TabbedPagerScaffold` expanded branch, `isExpandedWidth()` /
  `WindowSizeClass`, a `*WideLayout` two-pane layout, `w600dp` resources,
  or tablet screenshot previews). Merely running a stretched phone
  layout does not count as ✅: it is 🚧 where tablet scaling is
  intended, ❌ where tablet is out of scope.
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
  in Compose; emulator-verified). In-scope apps are ✅ (done
  2026-12-08); `games/*` XR is 🚧 (deferred by owner, to be done
  eventually); `watch` / `:watch:wear`, `keyboard`, `auto`, and
  `watch-faces/*` XR are ❌ (owner-excluded).
- **Car:** Android Auto only — `CarAppService` / `androidx.car.app`,
  `com.google.android.gms.car.application` metadata, or a MediaBrowser/
  media service declared for Auto. Android Automotive (AAOS) is
  ❌ intentional — intentionally unsupported and not counted. `auto`
  is our Android Auto host/projection app itself, hence ✅ (host,
  not a hosted app); its Phone cell is ✅ for pairing/status UI.

## Notes

- `auto`: NOT a phone app by purpose (head-unit projection; verify with
  `./dhu`, not a phone screen) — Phone ✅ only for the pairing/status
  UI; Tablet ❌ (not planned; head-unit host); Car ✅ as the Auto host.
- `cast` vs `cast/tv`: `cast` is the phone sender (TV ❌); `cast/tv`
  (`:cast:tv`) is the TV receiver (Phone/Tablet ❌, TV ✅). `home` is
  one APK that is the TV hub on TV and the hub controller on phone.
- `launcher` is one APK routing phone / TV (UiMode) / watch
  (`WearMainActivity`); Tablet 🚧 — no expanded/wide layout yet, but
  tablet scaling is intended under the phone+tablet+Wear rule.
- `games/hub` Tablet ✅ via `TabbedPagerScaffold`; its TV controller-pad
  screen (`:sdk:controller`) is not a leanback TV app, so TV ❌. Other
  games have no adaptive tablet layout yet, so Tablet 🚧 (tablet
  scaling intended); `games/*` XR is 🚧 (deferred by owner).
- Car ✅ evidence: `music` (`MusicCarAppService`, MEDIA), `weather`
  (`WeatherCarAppService`), `communicate` (`CommunicateCarAppService`),
  `maps` (`MapsCarAppService`, NAVIGATION/POI) — each declares
  `com.google.android.gms.car.application` / `androidx.car.app` in its
  manifest. No other app (incl. `youpipe`) declares Auto support.
- Tablet: former ❌ cells are 🚧 under the owner's rule that apps
  must render well on phone+tablet+Wear with no features lost, except
  form-factor-bound rows: `watch-faces/*` ❌, `cast/tv` ❌ (TV-only
  receiver), `watch` ❌ (watch app row), `emergency` ❌
  (phone/watch-centric), and `auto` ❌ (head-unit host). `keyboard`
  Tablet 🚧 (borderline: settings/IME should scale to tablet).
- Watch borderline calls (one line each):
  - `astronomy` Watch ❌ — sky viewing needs the phone's sensors and
    screen; a wrist summary has no job to do.
  - `calculator` Watch 🚧 — a basic watch calculator is plausible.
  - `cast` Watch ❌ — casting is a phone-to-TV job; no watch role.
  - `education` Watch ❌ — lesson content is heavy creation/study.
  - `emergency` Watch 🚧 — SOS is phone/watch-centric by purpose.
  - `euicc` Watch ❌ — eSIM provisioning is setup-heavy, not glanceable.
  - `everysync` Watch ❌ — sync engine is heavy/background, no watch UI.
  - `files` Watch ❌ — file browsing/management is heavy on a watch.
  - `globalesim` Watch ❌ — phone eSIM plans have no wrist job.
  - `measure` Watch ❌ — camera/AR measurement is phone-sensor bound.
  - `parentalcontrols` Watch ❌ — supervision config is heavy setup.
  - `passwords` Watch ❌ — a credential vault does not belong on a wrist.
  - `photos` Watch ❌ — photo browsing is not a glanceable companion.
  - `screentime` Watch ❌ — phone-usage statistics have no wrist job.
  - `speech` Watch ❌ — system STT/TTS service, no companion UI planned.
  - `things` Watch ❌ — BLE bottle/scale companion has no wrist job.
  - `tuner` Watch ❌ — tuning needs the mic held at the instrument.
  - `uniflix` Watch ❌ — video catalog browsing and streaming have no
    watch build; Uniflix targets phone, TV, and XR only.
  - `vpn` Watch 🚧 — a connect/status toggle is a watch control.
  - `health` Watch ❌ — the Health watch app was removed by owner
    decision; phone sensors/charts are the experience.
  - `youpipe` Watch ❌ — video streaming belongs on phone, tablet, TV,
    and XR, not a watch.
- TV: only `photos` 🚧 (leanback viewing) and `weather` 🚧 (ambient
  TV) join the existing TV ✅ apps; `maps` TV ❌ (no leanback job); every
  other former TV ❌ stays ❌ (TV is media/home/store/launcher/cast only).
- Car: only `findfamily` 🚧, `taxi` 🚧, and `openassistant` 🚧
  (voice in car) join the existing Car ✅ apps; every other former
  Car ❌ stays ❌ (navigation/media/communication-adjacent only).
- XR: in-scope apps ✅ done 2026-12-08; `games/*` XR 🚧 deferred by
  owner ("we will get to games eventually"); `watch`, `keyboard`,
  `auto`, and `watch-faces/*` XR ❌ owner-excluded.
- Surprises found while compiling this: `globalesim` and `uniflix` are
  in `settings.gradle.kts` but missing from the root `AGENTS.md` app
  index line; `.llms/repo-map.md` referenced by `AGENTS.md` does not
  exist in this checkout; `youpipe` and `uniflix` are full TV apps
  (separate `TvMainActivity`, banner) in the same APK as phone.

## Out of scope / intentional

- Android Automotive (AAOS): ❌ intentional — intentionally
  unsupported (Car = Android Auto only).
- XR: in-scope apps ✅ done 2026-12-08; `games/*` XR 🚧 deferred by
  owner; `watch` / `:watch:wear`, `keyboard`, `auto`, `watch-faces/*`
  XR ❌ owner-excluded.
- `watch-faces/*`: Watch Face Format faces run only on a watch
  (Phone/Tablet/TV/XR/Car ❌).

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
