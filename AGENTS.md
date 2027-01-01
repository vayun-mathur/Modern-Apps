Monorepo: ~100 Gradle modules + Rust workspace. Do scoped work only.

## 1. Scope first (law)
1. Each module has its own `AGENTS.md` (e.g. `notes/AGENTS.md`, `games/voxels/AGENTS.md`, `library/ui/AGENTS.md`) — auto-loaded on read. Read it instead of listing the dir.
2. State `Scope: <dir/> + <shared>` before any scan. Stay inside those prefixes.
3. Expand only with one-line justification. Never root-recurse.
4. Don't read `CONTRIBUTING.md` whole (26KB). Pull a section only on demand.
5. Prefer 1 targeted read over 10 searches.
6. **Keep `AGENTS.md` current (mandatory).** If your change adds, removes, renames, or alters anything a module's `AGENTS.md` documents — entry files, key files, architecture/data-flow, features, gotchas, verification commands, module purpose — update that module's `AGENTS.md` (and this root file, when the change is repo-wide: conventions, shared-module ownership, app index) **in the same change**. Facts that stopped being true (removed deps, renamed files, dead behavior) must be corrected or deleted, not left standing. A change that makes an `AGENTS.md` claim false is incomplete. Conversely, don't churn `AGENTS.md` prose for changes it doesn't document.
7. **`AGENTS.md` describes the current state only.** No history: no changelogs, "previously/formerly/used to" narratives, migration stories, commit references, or dated change notes. Write present-tense descriptions of how the module works now; when you touch an `AGENTS.md`, strip historical content you find (keep any present-tense lesson, drop its narrative).

### How to pick scope
| Task | Scope |
| :--- | :--- |
| UI bug in one app | that app + `library/ui` |
| DB / Room | that app + `library/room` |
| Network / TLS / certs | that app + `library/network` |
| Icons, scaffold, theme, messenger | that app + `library/ui` |
| Cross-app share / assistant tool | both apps + `library` (DTO in `library.intents.<app>`) |
| New app module | `settings.gradle.kts` + `build-logic/` + reference app (`backup/`, else `notes/`) |
| Store listing / screenshots | that app + `metadata_data/` |
| Rust / JNI / native | that app's `src/main/rust/` + root `Cargo.toml` |
| Build convention change | `build-logic/` only |
| Lint rule change | `lint-rules/` only |
| Games hub achievement | game + `sdk/games` |

### Shared modules (only pull when row above says so)
| Module | Path | What it owns |
| :--- | :--- | :--- |
| base | `library/` | nav keys, `AssistantIntent`, IPC DTOs (`library.intents.<app>`), `DatabaseItem` interfaces, backup/DataStore/game-hub helpers |
| ui | `library/ui/` | `Icons.kt` + generated wrappers from `library/ui/icons.tsv` (ONLY `Icon()`/`painterResource()` allowed there and in the generated source), `AppScaffold` family, `DynamicTheme`, messenger/`AppMessages`, motion helpers |
| network | `library/network/` | `NetworkClient` (HTTP/2 pooled + `HttpURLConnection` fallback, WebSocket, `StaticMirror`; TLS enforced by OS `network_security_config.xml`), `OfflineAware` banner |
| room | `library/room/` | Room 3 + OS `sqlite-framework` (`AndroidSQLiteDriver`) + SQLCipher v4 migrator (`implementRoom(libs)`) |
| map / ml / ocr | `library/map/`, `library/ml/`, `library/ocr/` | vector maps (INTERNET itself) / inference / OCR |
| image/media | `library/image/`, `library/media/` | image loading (offline-local; network apps opt into HTTP via `Builder.remote()` with a `NetworkClient` fetch fn) / AV playback |
| e2ee-p2p | `library/e2ee-p2p/` | E2EE, p2p, `Hkdf` |
| widgets/work | `library/widgets/`, `library/work/` | Glance widgets / WorkManager |
| weartiles | `library/weartiles/` | Wear OS Tiles (`MaTileService`, ProtoLayout) — watch equivalent of Glance widgets |
| xr | `library/xr/` | Android XR scaffolding (`XrCapabilities`, `SpatialAppHost`) — the only module depending on the Jetpack XR SDK |
| xr-stub | `library/xr-stub/` | Non-spatial stand-in for `library/xr` with the identical public API and no XR native libraries; `common-conventions-app` substitutes it for `:library:xr` in phone/watch form-factor builds (`-PformFactor=phone\|watch`). Universal/spatial builds (the default) use the real module. Public API changes in `library/xr` must be mirrored here in the same commit |
| biometric/ink | `library/biometric/`, `library/ink/` | biometric / stylus ink |
| log | `library/log/` | `Log` facade + `LogBuffer` ring + `CrashCapture` |
| seccomp | `library/seccomp/` | Pure-Rust seccomp-BPF explicit syscall allowlist (`SeccompInitProvider` auto-installed across all apps via `common-conventions-app`/`common-conventions-wear`, capability-scoped `socket()`, namespace-blocked `clone()`) |
| rageshake | `library/rageshake/` | shake detection + `RageshakeContract`/`SystemRageshakeClient` + `rageshake.zip` building + report dialog; consumed by `library/ui` (the shell: `RageShakeHost` via `MaActivity`, `installRageShakeOverlay()` elsewhere) as an implementation dep and by `:rageshake` (the standalone MAOS headless system provider) — regular apps never see it. Reports are saved files uploaded by the user at `git.maproj.org/rageshake`, never network calls from the app |
| downloadservice | `library/downloadservice/` | foreground downloads (INTERNET itself) |
| format | `library/format/` | relative-age bucketing + `"<amount>m ago"` wording (opt-in; calendar dates stay in `library/ui` `DateString`) |
| findfamily-core | `library/findfamily-core/` | FindFamily shared KMP brain (wire, invite fingerprint/security code, PairAuth, NoShow, FirstRun, waypoint hysteresis) for `findfamily/` + `apple/FindFamily/`; spec in `docs/specs/findfamily-spec.md` |
| locationprovider | `library/locationprovider/` | location abstraction |
| js-engine | `library/js-engine/` | Pure, safe Rust JavaScript engine crate (`ma_js_engine`, `#![forbid(unsafe_code)]`, zero C deps, no JNI symbols) shared by `uniflix_js` and `youpipe_extractor` |
| aosp-stubs | `library/aosp-stubs/` | compile-only hidden-API stubs |
| sdk:games/cast/openassistant | `sdk/games/`, `sdk/cast/`, `sdk/openassistant/` | achievements / casting / assistant tools |
| build-logic | `build-logic/` | `common-conventions-app`, `common-conventions-library`, `common-conventions-wear`, `VersionInfo` (shared `version.txt` read), `launcherIcon`, `networkSecurity`, `rustNativeLib` |
| lint-rules | `lint-rules/` | ToastUsage + DirectComposeAnimation + FileLength + DirectAndroidLog + DialogAsRoute + RouteScreenshotCoverage + FixtureDeterminism + NoDeadClick + LibraryUiString + StringScreenshotCoverage + XliffPlaceholder + StringCategory (fatal) + others |

### Apps (Gradle key → dir)
Reference: `backup/` satisfies every rule; `notes/` second + `intents/` demo. `camera` + `games/voxels` hand-commit screenshots.
`clock`, `notes`, `calendar`, `launcher`, `todo`, `maps`, `camera`, `findfamily`, `contacts`, `appstore`, `weather`, `communicate`, `music`, `email`, `securemail`, `wallet` and `openassistant` are single merged APKs for phone and watch (watch experience inside the phone app's module; `watch-wear/` (`:watch:wear`) is the only separate companion APK, sharing `watch`'s applicationId/signing).
`appstore→appstore/` `astronomy→astronomy/` `auto→auto/,auto/protocol/` `backup→backup/` `books→books/` `calculator→calculator/` `calendar→calendar/` `camera→camera/` `cast→cast/,cast/protocol/` `home→home/,home/protocol/` `clock→clock/` `code→code/` `communicate→communicate/` `contacts→contacts/` `education→education/` `email→email/` `emergency→emergency/` `euicc→euicc/` `everysync→everysync/` `files→files/` `findfamily→findfamily/` `findfamily-ios→apple/FindFamily/` (SwiftPM/xtool, not Gradle) `flashcards→flashcards/` `fooddelivery→fooddelivery/` `health→health/` `keyboard→keyboard/` `launcher→launcher/` `logviewer→logviewer/` `maps→maps/` `measure→measure/` `music→music/` `musichoarder→musichoarder/` `networklocation→networklocation/` `news→news/` `notes→notes/` `office→office/` `openassistant→openassistant/` `passwords→passwords/` `pdf→pdf/` `photos→photos/` `podcasts→podcasts/` `rageshake→rageshake/` `recipes→recipes/` `recorder→recorder/` `remote→remote/` `rewind→rewind/` `parentalcontrols→parentalcontrols/` `screentime→screentime/` `setupwizard→setupwizard/` `share→share/` `speech→speech/` `taxi→taxi/` `things→things/` `todo→todo/` `translate→translate/` `travel→travel/` `tuner→tuner/` `updater→updater/` `vpn→vpn/` `weather→weather/` `watch→watch/,watch-wear/` `watch-faces-*→watch-faces/<face>/` (resource-only WFF face APKs) `web→web/` `wallet→wallet/` `youpipe→youpipe/,youpipe/extractor/` `games-hub→games/hub/` `games-kart→games/kart/` `games-arrows→games/arrows/` `games-chess→games/chess/` `games-logicgate→games/logicgate/` `games-minesweeper→games/minesweeper/` `games-nonogram→games/nonogram/` `games-pipes→games/pipes/` `games-solitaire→games/solitaire/` `games-sudoku→games/sudoku/` `games-unblockjam→games/unblockjam/` `games-voxels→games/voxels/` `games-wordmaker→games/wordmaker/`
Slash == colon for Gradle (`games/voxels` == `games:voxels`).

### Never scan
`target/`, `scripts/`, `build/`, `.gradle/`, `.kotlin/`, `*/build/`, `*/schemas/` (single file ok), `metadata_data/photos/`, `third_party/`, `firmware/`, `*.onnx`, `*.log`, `personal/`.

### Backend server (outside this repo)
The backend (relay server for findfamily/everysync/office/voxels) lives outside this repo:

- Server checkout: `../location_share_server` (sibling of this repo root). On this dev machine: `C:\Users\Vayun\Documents\code\location_share_server`.
- Live server SSH: `ssh root@87.86.80.39`
- Server env template: `../location_share_server/.env.example` (copy to `../location_share_server/.env`, never commit secrets).
- The server's canonical API host is `api.maproj.org` (same Cloudflare FIRST_PARTY pins). Legacy `findfamily.cc` / `api.findfamily.cc` still serve every API path identically so older app versions keep working.
- Cloudflare R2: see `../location_share_server/src/handlers/os_admin.rs` for `R2::from_env()`; required vars `R2_ACCESS_KEY_ID`, `R2_SECRET_ACCESS_KEY`, plus `R2_ENDPOINT` or `R2_ACCOUNT_ID`.

## 2. Conventions (check every time)
- `Toast` banned (fatal lint). Use `rememberMessenger().show()` in composable, `AppMessages.show()` elsewhere.
- Never `Icon()`/`painterResource()`/`androidx.compose.material.icons.*` in app. Icons are generated from `library/ui/icons.tsv` by `GenerateIconsTask` (build-logic) at build time: add an icon = one manifest line + rebuild; never hand-edit the generated file. A wrapper not in the manifest does not exist, so a missing icon is a compile error.
- Never raw `Scaffold`. Use `AppScaffold` family. Refresh/loading indication goes through the scaffold's pull-to-refresh box (`isRefreshing`/`onRefresh`/`refreshEnabled` on `AppScaffold` family; TV: `TvAppFrame.isRefreshing`/`TvLoading` top indicator), never a standalone `LoadingState`/`LoadingIndicator`/`CircularProgressIndicator`/`ContainedLoadingIndicator` or hand-rolled pull-to-refresh in app UI (fatal `ScaffoldLoading` lint). Truly local progress is a non-icon affordance (disabled state, progress text); real determinate progress is a `LinearProgressIndicator(progress=...)` bar. Exception marker only for library-internal helpers and genuinely non-screen contexts. Never raw `androidx.compose.animation` at call site — use `library.ui` helpers. Never `imePadding()/navigationBarsPadding()/systemBarsPadding()` in `library.ui`.
- Screen-level search goes through the scaffold's `search` parameter (`search = ScaffoldSearch(query, onQueryChange, placeholder)` on `AppScaffold`/`DetailScaffold`/`DetailLazyColumn`/`LazyListScaffold`; the field renders AS the top app bar in its title slot, title replaced, above the refresh box), never a standalone `CommonSearchBar`/`SearchBar`/`SearchBarInputField` or search-identified `TextField`/`OutlinedTextField` in app UI (fatal `ScaffoldSearch` lint). The `AppScaffold(topBar=...)` overload, `SetupScaffold`, and `TabbedPagerScaffold` (pages own their scaffolds) have no search slot by design; TV uses its own text field. Dialog/sheet/drawer-local filters and expandable overlay search with no scaffold host use the exception marker only.
- Search hints say "Search" unless they convey valuable info such as the active search engine in web.
- Room 3 only. Literal `androidx.room.` flagged even in comments. Never `buildDatabase()` at call site — subclass `library.room.RoomRepository`.
- Network only via `library.network.NetworkClient` with per-app `networkSecurity { ... }` OS-level `network_security_config.xml` CA pinning and domain allowlists (built from `build-logic/ca/`).
- Package roots closed set: `ui data domain platform network intents service provider widget notifications sync telephony`. No `util/`. One public `@Composable` per file, named as file. `domain/` pure (no Android/Compose).
- Package grammar is normative in `docs/architecture/package-structure.md`: package segments name responsibilities/features, never generic buckets (`util`, `common`, `helper`, `manager`, `api`, `viewmodel`, …) or UI toolkits. Widget code is flat in `widget/` — never `widgets/`, `widget/glance/`, `glance/`, or any `widget.<child>/`.
- Every app with networking has exactly one public `network.Networking` entry point. It owns `NetworkClient`, URLs, endpoint paths, auth headers, retries, and status mapping. No package outside `network/` (and `library.network`) may construct raw API requests.
- Every native library has exactly one guarded wrapper in `platform/` named `<Feature>Native`; it is the only `System.loadLibrary` caller for that library and exposes availability instead of letting initialization fail. JNI-frozen FQNs are the only package exceptions and must carry the verbatim JNI marker.
- Every app has exactly one preferences owner in `data/` named `<App>Prefs`; only it opens the app’s DataStore/SharedPreferences, and it recovers from corruption with documented defaults. Persisted/external decoding goes through non-throwing helpers in `data/` or `domain/`; Room converters never throw.
- Every exported entry point has one validated contract in `intents/`; entry points consume validated values only. Regexes must be Android-ICU-valid (escape literal braces outside quantifiers/character classes). Widgets render from one immutable snapshot and use fallbacks for missing keys/items. One widget, one file: every file in `widget/` declares a `MaWidget` subclass at top level together with its receiver; no helper-only files in `widget/` (helpers nest inside the widget; non-Glance app helpers belong to their own root).
- Escape hatches verbatim: `// PACKAGE STRUCTURE EXCEPTION (JNI)`, `// RAW SCAFFOLD EXCEPTION: <reason>`, `// TOAST EXCEPTION: <reason>`, `// RAW ANIMATION EXCEPTION: <reason>`, `// SCAFFOLD LOADING EXCEPTION: <reason>`, `// SCAFFOLD SEARCH EXCEPTION: <reason>`, `// DIALOG LOCAL EXCEPTION: <reason>`, `// FIXTURE RELATIVE-TIME EXCEPTION: <reason>`, `// DEAD CLICK EXCEPTION: <reason>`.
- Test/screenshot fixtures are deterministic (fatal `FixtureDeterminism` lint): no `Clock.System.now()`/`LocalDate.now()`/`LocalDateTime.now()`/`Instant.now()`/`System.currentTimeMillis()` or unseeded `Random()`/`UUID.randomUUID()` in `src/test`/`src/screenshotTest` — use named fixed constants or a seeded `Random(seed)`; deadline-polling/elapsed/freshness-assert idioms in unit tests are not fixtures. Code that must seed relative to the SUT's real clock uses `// FIXTURE RELATIVE-TIME EXCEPTION: <reason>`.
- App UI must not use `:library:ui` strings (fatal `LibraryUiString` lint): `library/ui`'s `strings.xml` is the wording of the shared components themselves, so an app screen borrowing an entry shares one translation with that component even where their contexts need different words. Declare the string in the app's own `res/values/strings.xml` (all locales) and use the app's own `R`; only `library/ui` components use the library entries.
- Every translatable string needs a red-box screenshot capture (fatal `StringScreenshotCoverage` lint): every `<string>`/`<plurals>` in an app with `src/screenshotTest` must appear with a non-empty pixel bounding box in `metadata_data/photos/<module>/strings.json` (generated by `./gradlew :<module>:metadata`) so `git.maproj.org/translate` shows translators the string highlighted in context. Use `@Preview(group = "translate", ...)` for non-store states (empty states, error banners, snackbars, dialogs) so F-Droid listings stay clean, and wrap custom-theme previews in `PreviewStringCapture { ... }`. Only genuinely non-UI strings (manifest labels, notification channels, OS chooser titles, widget provider XML descriptions) may use `<!-- STRING SCREENSHOT EXCEPTION: <reason> -->`.
- Every format placeholder in English `values/strings.xml` must be wrapped in `<xliff:g id="<semantic_name>" example="<sample>">...</xliff:g>` (fatal `XliffPlaceholder` lint): no bare `%1$s`/`%1$d` specifiers outside `<xliff:g>`, and every `<xliff:g>` carries a non-blank `id` (unique within the string/item) and `example` so `git.maproj.org/translate` renders atomic named chips instead of raw printf syntax.
- String categories (fatal `StringCategory` lint): `values/strings.xml` entries are grouped on `git.maproj.org/translate` into `visual` (default, unmarked), `tts` (`<!-- STRING CATEGORY: tts -->`, spoken aloud by TTS; exempt from `StringScreenshotCoverage`), and `accessibility` (`<!-- STRING CATEGORY: accessibility -->`, TalkBack/alt-text descriptions read aloud to blind users — describe controls clearly without redundant role words like "button"/"icon").
- No dead clicks (fatal `NoDeadClick` lint): a Button/IconButton/FAB/MenuItem/ListItem-clickable in `src/main` with an empty/comment-only `onClick` and no `enabled = false` is an error — wire it, disable it honestly, or demote it to a non-button container. Display-only label chips are excluded by widget type; drag-handle grips use `// DEAD CLICK EXCEPTION: <reason>`.
- Startup loading (`Route.Loading`): apps whose home screen loads data asynchronously start on a dedicated `Route.Loading` destination via `rememberLoadingNavBackStack` (`LoadingPage()` metadata) — or `rememberOverlayLoadingNavBackStack` (`OverlayPage()` + `SheetLoadingContent()`) when layered over an instant persistent host such as a live map — and resolve in place once an explicit initial-load flag (`hasLoaded`) flips true (even when empty). The loading screen keeps real home chrome (top/bottom bars, tabs, drawers, sheets, instant background elements like maps or wallpaper), omits any empty-state or add-data prompt, and shows the scaffold loading indicator (`isRefreshing = true, refreshEnabled = false`).
- Phone/Watch UI separation: no phone app may mention its watch companion app in phone UI (sync stays silent in the background), except `watch/` itself, `findfamily/` (shows the watch as a secondary device in its list), and `appstore/` (install-on-watch controls when a watch is connected).
- detekt rules live in `detekt.yml` (ui/domain/odf/service scoping rationale inline). Fix code, not config, to green a module.
- No comments in `.toml` or non-`strings.xml` `.xml` files outside `third_party/` (enforced by `python3 tools/structure_check.py comments`). `**/strings.xml` files may still contain comments (`STRING CATEGORY`, `STRING SCREENSHOT EXCEPTION`, translator notes).

## 3. Verify (slice touched, never whole repo)
```
./gradlew :<module>:compileDevKotlin -PformFactor=phone
./gradlew :<module>:lint -PformFactor=phone
./gradlew :<module>:checkMetadata -PformFactor=phone
```
Gradle defaults to a small daemon heap (`-Xmx8g`, Kotlin daemon `-Xmx16g`) with wide task parallelism (`org.gradle.workers.max=128`, `android.r8.maxWorkers=76` in `gradle.properties`; `./install all` escalates the Gradle/Kotlin daemon heaps and sets `-Pmodernapps.batchCargo=true -Pmodernapps.cargoParallelism=32`). R8 defaults to the single-threaded full-optimization `deterministicR8` profile (`android.r8.threadPoolSize=1`) for byte-reproducible F-Droid releases. For local phone/watch installs (`INSTALL_DETERMINISTIC_R8=1` opts back into `deterministicR8`), `./install` scales R8 by batch size — 1 app runs in-process inside the warm Gradle daemon (`-Pmodernapps.fastR8=inproc -Pandroid.r8.threadPoolSize=32 -Pandroid.r8.maxWorkers=1`), 2–8 apps run parallel 16-thread worker processes (`-Pmodernapps.fastR8=single -Pandroid.r8.threadPoolSize=16 -Pandroid.r8.maxWorkers=8`), and `all`/larger batches run 48 bounded 4-thread workers (`-Pmodernapps.fastR8=true -Pandroid.r8.threadPoolSize=4 -Pandroid.r8.maxWorkers=48`) — adds opt-in `-Pmodernapps.r8NoOptimize=true` (`build-logic/proguard-fast-local.pro`, `-dontoptimize` with full shrinking/signing intact; `INSTALL_R8_OPTIMIZE=1` keeps full optimization) on ≤8-app local installs, and excludes non-essential local release tasks (`lintVitalRelease`, Compose mapping, ART profile compilation, native symbol table extraction; pre-commit, pre-push, CI, and explicit `./gradlew :<module>:lintVitalRelease` remain intact). `:library:ui` trims `material-icons-extended` at build time via `ExtractUsedMaterialIconsTask` so R8 across all apps parses only the ~315 referenced icon classes instead of the full 84 MB / 11,105-class JAR. New build logic must be configuration-cache compatible. New/changed UI previews: `./gradlew :<module>:metadata`.
Rust builds filter built ABIs to `-PformFactor` (`phone`/`spatial` build `arm64-v8a` only; `watch` builds `armeabi-v7a` only when declared), use `[profile.release]` (thin LTO, 8 codegen-units, unified `/ma` path remapping; `-Pmodernapps.batchCargo=true` builds all workspace crates in one shared `cargo` invocation) for release/ambiguous tasks and `[profile.fast]` for dev tasks, overridable with `-Pmodernapps.rustProfile=release|fast`.
Variants: apps and libraries both define only `dev` and `release` build types (the AGP `debug` type's variants are disabled in both convention plugins; neither `dev` variant is debuggable, and both initialise from `release`). App `dev` consumes library `dev` by exact build-type match — the `matchingFallbacks` lists in the conventions exist only for external AARs, which ship just debug/release. Library unit tests run as `:module:testDevUnitTest` (`testBuildType = "dev"` in both conventions), so one library variant serves assembleDev and tests.
Form-factor builds: `-PformFactor` is mandatory for every Gradle invocation that configures an app module — there is no default and no universal/merged APK, and omitting it (or naming any other value) fails configuration. `phone` (arm64-only, `:library:xr-stub`, no XR manifest entries), `watch` (armeabi-v7a-only, `xr-stub`, watch uses-feature required), `spatial` (arm64-only, real `:library:xr`) and `tv` (arm64 + armeabi-v7a, `xr-stub`, leanback required) build the dedicated per-device APKs that the release pipeline publishes as `<app>-release.apk` / `<app>-watch-release.apk` / `<app>-spatial-release.apk` / `<app>-tv-release.apk` to the phone/watch/spatial/TV F-Droid-format repos; the App Store selects one per device at install time (see `appstore/AGENTS.md`). `./install` derives the form factor from its target device (8/9 → phone, watch → watch); `./check` and `./format` verify in the phone form factor. All form factors share applicationId, signing and versionCode.

## 4. Tools — use these, not raw gradle/adb
Work in repo dir. Experiments/logs go in `analysis/` (gitignored).

`./install` — build + session-install (handles `.idsig`/fs-verity + `versionCodeOverride` automatically; auto-selects Linux direct USB Enkaku ADB `tcp:127.0.0.1:15040` when `ADB_SERVER_SOCKET` is unset, `INSTALL_AUTO_DIRECT_ADB=0` disables; overlaps/collapses unchanged-skip + ZIP-delta ≥1 MiB probing into one ADB query; installs via 1-shot ZIP-delta or `tar | gzip -1` streamed `adb shell` with `--dexopt-compiler-filter skip` by default, `INSTALL_SKIP_UNCHANGED=0` / `INSTALL_DELTA=0` / `INSTALL_DEXOPT_FILTER=default` override):
```
./install <device> <module> [...]     # release by default; device (8|9|--device=watch) is required
./install [dev|release] <device> <module> [...]
./install voxels                      # shorthand → games:voxels; dooraccess → personal:dooraccess
./install dev games/voxels            # slash == colon
./install 9 contacts calendar         # multi-module, one gradlew invocation
./install 9 maps                      # device required: 8 = Pixel 8, 9 = Pixel 9, --device=watch = Pixel Watch
./install 9 all / ./install release 9 all # full repo (auto big-heap, fastR8, batchCargo, ZIP-delta push, batched .idsig, continuous pool)
./install --dry-run 9 contacts
```
Rules: `release` default (dev is almost never the right install), `dev` only when asked, `debug` blocked. Never uninstall / clear data (emulator-only exception, never touch physical device). Never give placeholder commands — output copy-pasteable.

`./dhu` — Desktop Head Unit loopback for `auto/` (Pixel 8 default):
```
./dhu                                 # adb forward tcp:5277 + live logcat → analysis/dhu-<ts>.log + DHU window
./dhu -NoLog                          # DHU only
./dhu -DeviceId <serial>              # non-default device
```

`./search` — scoped string search (bash only, `rg` when present, grep fallback). Pattern + optional `-m` (module) / `-p` (root package) filters, composable:
```
./search DB_NAME -m notes -p data      # both: data/ package of notes/ only
./search RoomRepository -m notes       # module only
./search NetworkClient -m web -p network # module + package combined
./search "foo" -m voxels               # shorthand → games:voxels; slash == colon; -m all = everything
./search "bar" -m notes --files-only --max 20
```
Never grep repo-wide when a filter will do. Always excluded: `target/ build/ .gradle/ .kotlin/ .git/ .llms/ analysis/ *.log *.onnx metadata_data/photos/`.

`./check` — static verification without building: `:<module>:detekt` (rules in `detekt.yml`) + `:<module>:lint` + `:<module>:ktlintCheck` + `cargo check/clippy/fmt/doc --locked` for Rust modules (workspace members via `-p`, standalone crates in-dir; `cargo fmt --check` is blocking — drift fails the script) + structure ratchets (`tools/structure_check.py`, manifests in `docs/structure/` — Wear protocol-pair drift, generated-source guard, exception-marker inventory, line-count ratchet against `line-budget.json`, and no-comments policy for TOML and non-`strings.xml` XML; runs on every invocation):
```
./check <module> [...]   # e.g. ./check notes backup; ./check voxels
./check all              # every app + library module (pure-JVM modules excluded)
./check structure        # only the structure ratchets
```
Findings fail the task. Only `notes/`, `backup/`, `library/ui/`, `games/voxels/` are detekt-clean today; other modules carry incremental backlog — fixing a module means `./check <module>` goes green, not config relaxation.

`./format` — auto-formatting (same module notation as `./check`):
```
./format <module> [...]   # ktlintFormat + cargo fmt (writes changes)
./format --check <module> # ktlintCheck + cargo fmt --check only
./format all              # every app + library module
```
Formatting (current state): Kotlin uses ktlint's standard rule set via the `org.jlleitschuh.gradle.ktlint` Gradle plugin (version pinned in `gradle/libs.versions.toml`; engine 1.5.0), applied by `common-conventions-app`/`common-conventions-library` so every app/library module has `ktlintFormat`/`ktlintCheck`. Style is the root `.editorconfig` (indent 4, max line 120, LF, final newline), which ktlint reads natively. Generated sources and `*.kts` build scripts are excluded (scope is `src/**`). `./check` enforces formatting per module (`:ktlintCheck` beside detekt/lint; `cargo fmt --check` blocking for Rust — style in the root `rustfmt.toml`, max_width 100; the rustfmt component is required: `rustup component add rustfmt`). `./check all` and `./format all` additionally run the workspace-wide `cargo fmt --all`, covering workspace crates with no Gradle module (`scripts/`, `third_party/`, `library/tilecodec`, `library/gpu`, `library/jni-http`, `library/vision`, `communicate-dev/src/main/rust-mls`), and check/format any standalone crate that is not a workspace member in its own dir. Rule exceptions: no ktlint rule is disabled. The one configured knob is `ktlint_function_naming_ignore_when_annotated_with = Composable` in `.editorconfig` — composables are PascalCase by repo convention (one public `@Composable` per file, named as the file), so the rule must not demand camelCase for them. Roll out module by module: `./format <module>` plus manual fixes for non-autocorrectable findings, then `./check <module>` green.

### On-device file map (per-module `AGENTS.md` carries concrete names)
- Room (`RoomRepository`, `DB_NAME` in `data/`): `/data/data/<pkg>/databases/<DB_NAME>` (+ `-wal`/`-shm` sidecars). Plaintext SQLite via OS `sqlite-framework` (`AndroidSQLiteDriver`); legacy SQLCipher v4 files migrate atomically on first open. `getDatabasePath`/`deleteDatabase`/`LEGACY_*` names are the same dir.
- DataStore: `preferencesDataStore(name=X)` → `/data/data/<pkg>/files/datastore/X.preferences_pb`; shared `DataStoreUtils` → `/data/data/<pkg>/files/datastore_default.preferences_pb`.
- Downloads (`InitialDownloadChecker`/`InitialModelDownloadChecker`, file lists in `platform/` or `data/`): each `fileName` → `/storage/emulated/0/Android/data/<pkg>/files/<fileName>` (`+.part` while downloading).
- Assets (`src/main/assets/`): APK-bundled, read via `AssetManager` — no on-device path. Library assets ship inside each dependent APK.
- Library modules have no `applicationId`: paths resolve under the hosting app's `<pkg>`.

## 5. Git / safety
- Other agents share the tree. Prohibited except reading state: `stash/revert/reset/checkout . /clean` etc. Only `add` + `commit` allowed, and only paths you changed — check `git status` first, never `add -A/.`, never stage without committing instantly.
- **One feature = one commit (mandatory).** A single logical feature, fix, or infrastructure change is exactly one commit, no matter how many apps, modules, files, or steps it touches. Never split one feature into per-app, per-module, per-OS, per-file, or per-step commits; never make a sequence of small commits for the parts of one change. If a change spans shared build logic, many apps, the server contract, and docs, it still lands as one commit once the whole feature works and is verified. Only genuinely independent features/fixes (different purpose, separately reviewable, separately revertible) get separate commits. When in doubt, squash into one.
- Commit message: line 1 is ≤80 chars, always in the format `appname: short description (#iss)` (for a repo-wide feature, use the owning area, e.g. `build-logic:`, `appstore:`, or `release:` as the prefix). Then a blank line and a full body: what changed and why, the context (bug/symptom, root cause, constraints, alternatives rejected), notable implementation details, user-visible effect, and how it was verified. Write in plain prose/bullets, wrapped at ~72 chars. The body feeds AI-written release notes, so make it complete; never stop at one line.
- LF only; never commit line-ending churn. `FAIL_ON_PROJECT_REPOS` — never add repos in modules. Read `privacysecurity/supply-chain-risks.md` and `privacysecurity/attack-surface.md` before adding a new third-party dep or external server.
- **Lint gate (mandatory).** No change merges into the local main branch without its modules' lint checks green: the agent verifies `./gradlew :<module>:lint :<module>:lintVitalRelease` (plus unit tests) in its worktree before committing, and the parent re-runs release lint for every module a cherry-picked commit touches before merging. The `.githooks/pre-commit` hook (enable once per clone with `git config core.hooksPath .githooks`) enforces this at the actual merge point — it runs release lint for every staged module whenever a commit is made on main and rejects the commit on failure; `.githooks/pre-push` is only a backstop for pushed ranges. Never bypass with `--no-verify`; fix the module instead.
