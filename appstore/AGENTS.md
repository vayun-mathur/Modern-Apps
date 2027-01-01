# AGENTS.md — appstore/ (':appstore')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `appstore/` + allowed shared modules. Do not root-scan.

_Install: ./install appstore (dev by default)._
- TV banner: `android:banner="@drawable/tv_banner"` on the application and on `ui.tv.TvMainActivity` (Modern-Apps banner family PNGs in `drawable-xhdpi`/`drawable-xxhdpi`: shared #17191F background, indigo accent chip with the `store` launcher-icon symbol, white "App Store" wordmark); TV rows load that art, phone/watch icons are unchanged.
- Gradle: :appstore / dir: appstore/
- Package roots present: ui, data, domain, platform, intents, sync
- Entry files: MainActivity.kt (sole phone/TV launcher; routes watches to WearMainActivity), Route.kt (Loading startup route + home/search/library tabs + Sources/Detail/Browse/Screenshots/UninstallDialog pushed routes), ui/WearMainActivity.kt
- Deps: :library:room, :library:network, :library:work, :library:image, :library:tv, :library:wearlink, :library:log, :library:xr, Wear Compose (material + foundation)
- Metadata: metadata_data/appstore.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** Security-first app store — seven sources (own repo, curated mirror, F-Droid, IzzyOnDroid, Accrescent, Play, Watch Faces) with every download signature-checked and a plain-language security tier per app (who could push a malicious update). Watch Faces is a first-party signed repo like the other two, but its listings install only on a watch, so the source — option and listings alike — is shown only while a watch is connected; it is on by default like the other first-party sources.
**Key features:**
- Multi-source catalogs: F-Droid, IzzyOnDroid, and Accrescent (pre-filtered, verified first-party F-Droid v2 mirrors on `static.maproj.org` under OS-enforced `TrustTier.FIRST_PARTY`), anonymous Play (no Google account — `:appstore`'s only opt-in third-party server), and GrapheneOS bundle one-tap
- Top filters filter by source (search) or category (home); there is no TV filter chip — catalogue results are limited to TV-compatible apps only when the device itself is a TV (`FormFactor.isTv`, applied by `CatalogRepository` on every read)
- Wide-screen / tablet layouts: phone screens adapt via `:library:ui`'s `WindowWidthClass` (`isMediumWidth`/`isExpandedWidth`), `adaptiveGridCells`, and `DesktopMaxWidthContainer` — multi-column app grids on Home, Search, Library, and Browse, `DesktopMaxWidthContainer` on Sources and empty states, and a balanced two-column `AppDetailScreen` on `Expanded` screens (phone `Compact`, Wear, and TV layouts stay distinct)
- Deep links (`market://details`, `play.google.com/store/apps/details`, `f-droid.org/.../packages/...`, `apt.izzysoft.de/fdroid/index/apk/...`, `accrescent.app/app/...`) validate scheme, host, path, and Android package syntax in `data/ExternalLinks.kt` (`parseExternalLink` records the origin repo for F-Droid and IzzyOnDroid links); when a deep-linked package is absent from enabled catalogues or explicitly linked from F-Droid/IzzyOnDroid while hosted elsewhere, `data/FilteredRepoLookup` checks the mirror's `filtered.json` sidecar (in-memory TTL cache, graceful offline/404 fallback) and surfaces the exact filter reason via `AppMessages.show` (popping missing filtered-only deep links via `AppStoreDetailOps.loadDetail`); the system Settings app-info Store link (`ACTION_SHOW_APP_INFO` on `MainActivity`, package in `EXTRA_PACKAGE_NAME` with no data URI, validated by `ExternalLinks.parseShowAppInfoPackage`) opens the same detail page and is what makes Settings' "App details — App installed from App Store" row enabled for apps this store installed; `AppStoreViewModel` preserves search query, source filters, and selected category across process death via `SavedStateHandle`
- Install pipeline: `InstallCoordinator` → `SessionInstaller` → `InstallStatusReceiver`, verified by `InstallVerifier` (APK certs, signed-jar index, source stamps) before the system installer sees anything
- App archiving (API 35+): `platform/AppArchiving` is the only seam onto the archiving APIs (all gated on API 35, no reflection); `data/installer/UnarchiveReceiver` (exported, provenance-checked against the OS installer record and archived state) answers the system's `ACTION_UNARCHIVE_PACKAGE` by reporting `UNARCHIVAL_OK` and reinstalling through the ordinary verified pipeline with `SessionParams.setUnarchiveId`, so the system restores archived user data — the platform supplies no APK. Archived apps appear in the installed sweep (`InstalledInfo.isArchived`, restored not updated) and the detail page offers Restore (and Archive for an installed app) instead of Open/Install
- `UpdateCheckWorker` background checks; outdated-target-API apps refused, not hidden
- App-detail permissions breakdown: `domain/PermissionCatalog` classifies, deduplicates, and orders manifest permissions (populated from Play and F-Droid v2 `usesPermission`/`usesPermissionSdk23`, cached in `CachedAppEntity.permissions`) into four sensitivity tiers (`USER_DATA`, `CAPABILITY`, `NO_USER_DATA`, `OTHER`) rendered with localized titles, plain-English descriptions, sensitivity pills, and raw manifest constants in `ui/AppPermissionsSection` (phone) and `ui/tv/TvStorePermissionsSection` (TV)
- App-detail tracker breakdown: `FDroidJson.readTrackersV2` parses per-version static DEX `trackers` arrays from `index-v2.json` into `AppTracker(name, categories)` on `UnifiedApp.trackers` (`null` = unscanned, `emptyList()` = scanned with 0 trackers, non-empty = detected trackers), persisted as JSON in `CachedAppEntity.trackers` (DB v12) via non-throwing `packTrackers`/`unpackTrackers` helpers, and rendered in `ui/AppTrackersSection` (phone) and `ui/tv/TvStoreTrackersSection` (TV)
- OpenAssistant tools (read-only, in `intents/` behind the signature `ACCESS_APPSTORE` permission): `appstore_search_apps` searches the local catalogue (query, limit clamped to 10, summary capped at 120 chars) and `appstore_get_updates` returns an update count plus at most 10 app names; no install/update/uninstall action is exposed
**Architecture / data-flow:** `ui/` home/search/detail/library/updates/sources (+ `ui/dialogs/` stateless dialog contents for the `Route.UninstallDialog` / TV `UninstallDialog` routes) → `platform/AppStoreViewModel` (+ per-area `*Ops`, `AppStoreUiContract`) → `data/` providers per source (`*Repository`, F-Droid v2 and Play clients) + `data/installer/` + `data/security/`; `domain/SearchRanking` is pure ranking. Cold startup on both phone (`AppStoreHomeOps.initializeStore`) and TV (`TvStoreHomeOps.initializeStore`) sweeps stale downloads off the critical path, purges disabled sources, hydrates installed metadata (with launcher icons decoding asynchronously on `Dispatchers.IO` via `InstalledAppsRepository`), categories, and per-source Room recents in parallel, and flips `hasLoaded` before any network call runs. `CatalogRepository.sync` fetches, verifies, and parses all enabled F-Droid-format repos concurrently before applying Room writes in source-precedence order (`IZZY -> FDROID -> ACCRESCENT -> PROPRIETARY -> MODERN_APPS -> WATCH_FACES`); `FDroidAppProvider` verifies `entry.jar` first and skips downloading `index-v2.json` when `entry.json`'s `index.sha256` matches the hash persisted in `SettingsRepository` and cached rows exist in Room. The F-Droid, IzzyOnDroid, and Accrescent mirrors on `static.maproj.org` are pre-filtered and verified server-side against upstream developer-signing, reproducibility, and allowlist proofs before signing and publishing (including split-APK sets via `requiredSplitTypes` + `splitFilesFor`), so the client fetches only `entry.jar` and `index-v2.json` over OS-pinned `TrustTier.FIRST_PARTY`, tags F-Droid and IzzyOnDroid listings `reproducible = true`, and enforces on-device `entry.jar` signature pinning, `index-v2.json` SHA-256 verification, per-file APK SHA-256 + signing-certificate verification, and `AppProvider.filterTargetSdk` as defense-in-depth.
**Repo addresses:** all F-Droid-format repos are consumed from the static R2 bucket under OS-pinned `TrustTier.FIRST_PARTY` (`network_security_config.xml`) and signed with the same pinned first-party release key (`DefaultRepos.FIRST_PARTY_FINGERPRINT`) — `DefaultRepos.MODERN_APPS` = `https://static.maproj.org/fdroid/repo`, `DefaultRepos.PROPRIETARY` = `https://static.maproj.org/proprietary/repo`, `DefaultRepos.WATCH_FACES` = `https://static.maproj.org/watchfaces/repo`, `DefaultRepos.ACCRESCENT` = `https://static.maproj.org/mirrors/accrescent/repo`, `DefaultRepos.FDROID` = `https://static.maproj.org/mirrors/fdroid/repo`, `DefaultRepos.IZZY` = `https://static.maproj.org/mirrors/izzy/repo`.
**Form-factor variant repos:** `DefaultRepos.WATCH_VARIANTS` = `https://static.maproj.org/fdroid-watch/repo`, `DefaultRepos.SPATIAL_VARIANTS` = `https://static.maproj.org/fdroid-spatial/repo` and `DefaultRepos.TV_VARIANTS` = `https://static.maproj.org/fdroid-tv/repo` carry the watch/spatial/TV builds of Modern Apps (same packages as `MODERN_APPS`, dedicated per-form-factor APKs from `-PformFactor=watch|spatial|tv` release builds, signed with the same pinned release key). `WATCH_VARIANTS` and `SPATIAL_VARIANTS` are never catalog sources (`DefaultRepos.ALL`); on Android TV / Google TV (`FormFactor.isTv`, true when `FEATURE_LEANBACK` or `UI_MODE_TYPE_TELEVISION` is present regardless of `FEATURE_TOUCHSCREEN`), `CatalogRepository` syncs `DefaultRepos.ALL_TV`, which maps `AppSource.MODERN_APPS` directly to `DefaultRepos.TV_VARIANTS` (dual-ABI `arm64-v8a` + `armeabi-v7a` leanback APKs) and excludes `AppSource.WATCH_FACES` from TV sync, catalog reads, and search. `data/VariantRepository` fetches signed variant indexes, overrides `FDroidRepository.fetchRepoIndex` `targetAbis` to `["armeabi-v7a", "arm64-v8a"]` when fetching `WATCH_VARIANTS` so 64-bit-only phones keep 32-bit watch APKs with native libraries, caches parsed indexes in memory, and persists the verified package set under `cacheDir` for offline watch filtering. Variant resolution never silently falls back to the phone APK on fetch error or publish version skew: `sync/WearSyncManager` and `data/WatchCatalogFilter` restrict watch catalogs, phone-side "On your watch" controls (`AppWearSection`), and watch sends strictly to genuine watch builds (failing closed if `WATCH_VARIANTS` is absent or unreachable); `InstallCoordinator.resolveVariant` runs before `tvRefusal`, passes rows already synced from `TV_VARIANTS` through and fails closed on missing/unreachable TV or watch variants, and on Android XR (`android.software.xr.api.spatial`) uses the spatial build whenever present, fails closed when `SPATIAL_VARIANTS` is unreachable, and allows the standard `MODERN_APPS` build only when the verified spatial index cleanly omits that package. Every variant row's own URL/hash/size are verified identically to catalog rows. The Watch Faces repo is published by the server from the face APKs committed in `watch-faces/apks/`; its category (`WatchFaces.CATEGORY`) is never offered as a category chip, and its rows reach phone screens only under `WatchFaces.visible(enabled, watchConnected)`. The legacy origin addresses (`maproj.org/fdroid/repo`, `maproj.org/proprietary/repo`) keep serving external F-Droid clients and are named only as `LEGACY_*_ORIGIN_URL` constants: stored repo records and cached rows are keyed by URL, so `CatalogRepository.ensureDefaultRepos` prunes rows written under unsupported or legacy addresses and the next sync re-imports under the active ones.
**Entry points + reading order:** `MainActivity.kt` → `Route.kt` → `ui/AppRoot.kt` → `ui/HomePage.kt` → `platform/AppStoreViewModel.kt` → `data/CatalogRepository.kt` → `data/installer/InstallCoordinator.kt` → `data/security/InstallVerifier.kt`.
## One APK, three form factors (phone + TV + watch)
This module is the single App Store APK for phones, TVs and watches: same
`applicationId = "com.vayunmathur.appstore"` and signing on all three, as the
conduit signature check requires. The manifest deliberately declares no
`android.hardware.type.watch` feature (required=true would block
phones; required=false is disallowed for this feature), plus
leanback/touchscreen not-required and
`com.google.android.wearable.standalone=false`; distribution is
sideload/F-Droid, not Play's watch channel, so the APK installs on
phones, TVs and watches alike. `platform/FormFactor.kt`
reads `PackageManager.FEATURE_WATCH` at runtime: `MainActivity` (the
sole phone/TV launcher entry) forwards watches to `ui/WearMainActivity`
before any phone state loads; phones/TVs get the store UI (TV via
`ui/tv/TvMainActivity`). Form-factor receivers gate the same way —
`data/installer/InstallStatusReceiver` (phone/TV) and
`platform/InstallResultReceiver` (watch) each early-return on the wrong
form factor.

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial`
plus the XR controller/hand-tracking/eye-tracking input features, all
`required="false"`, and
`PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED`
into the merged manifest (nothing XR is hand-written in this module's
manifest). `MainActivity.Content` wraps `AppRoot` in `:library:xr`'s
`SpatialAppHost`: on headsets with spatial UI the store UI renders in a
spatial panel; everywhere else it renders directly, unchanged. The wrap
covers the phone root only: the watch forward in `MainActivity.onCreate`
and `Content`'s watch early-return run before it, and `TvMainActivity`
stays outside it, so the watch and TV experiences are untouched.

## Wear sync (Watch conduit client)
**Protocol:** shared wire types live in `:library:wearlink` at `com.vayunmathur.library.wearlink.appstore.WearSyncProtocol`; the golden-JSON test in `domain/WearSyncProtocolTest` pins the shared code's wire format.
- Catalog + watch-state sync: conduit data items (`/appstore/catalog`, `/appstore/watch-state`)
- Offers / install requests / sync requests / results: conduit messages (`/appstore/apk-offer`, `/appstore/request-install`, `/appstore/request-sync`, `/appstore/install-result`); APK bytes: conduit stream (`/appstore/apk/<package>`), verified size+SHA-256 against the preceding offer before PackageInstaller ever sees them
- **Transport: Watch conduit client** — phone side `sync/WearSyncManager` and watch side `sync/WearLinkBridge` both use `WearLinkClientNode` (Messenger to the Watch app's `watch_conduit` service, appId `appstore`); this app owns no RFCOMM link and holds no Bluetooth permission for this channel, so neither entry activity prompts for Bluetooth. With the Watch app absent the node reports `NotInstalled`/`Unavailable` and the sync stays idle; the catalog and watch state republish on conduit `Connected`. Scheduled push sync runs via `sync/ConduitSyncTriggerReceiver` (manifest, `CONDUIT` signature permission, inert on watches), which wakes the app to push its cached catalog snapshot; the watch open-on-phone request runs via `sync/OpenOnPhoneReceiver` (manifest, `CONDUIT` signature permission), launching the main activity when the conduit host broadcasts it for an app with no live registration. `FormFactor` picks the side at runtime.

## Watch experience (in this module)
- `ui/WearMainActivity` (a `WearShellActivity`, `exported=false`, entered only via `MainActivity`'s watch routing) gates upfront via `WearPermissionsGate` on `InstallPackages` (`REQUEST_INSTALL_PACKAGES`) and `POST_NOTIFICATIONS` (API 33+), then renders the whole watch store: one scrolling catalog/install list reading only the watch's persisted state, so it works standalone with whatever has already been downloaded.
- Watch state persists atomically in `data/WearStore` (`wear-catalog.json` / `wear-phases.json` / `wear-downloaded.json`, verified APKs under `wear-apks/`, deleted after successful install); `platform/WearInstaller` hands a verified APK to PackageInstaller on `Dispatchers.IO` and `platform/InstallResultReceiver` forwards the system prompt (with a notification fallback when backgrounded) and reports the verdict.
- A normal Wear OS app **cannot silently install**: verified APKs wait in app-private storage until the wearer taps Install and confirms the system PackageInstaller prompt. No state may claim otherwise.
- Watch listing screenshots are the `group = "wear"` previews in `src/screenshotTest/.../ui/WearMetadataPreviews.kt`, collected by `:appstore:metadata` into `metadata_data/photos/appstore/wear/`; phone shots use the `phone` bucket.

**Gotchas:**
- Signature verification is the product — never shortcut it for UX; trust-profile changes need adversarial review
- Anonymous Play auth sessions are fragile by nature; isolate Play failures from other sources
- Upgrades from app versions before v2.6.0 start fresh: the `AppDatabase` floor is DB v3 (the first AppStore database shipped, in app v2.6.4, so no released pre-v2.6.0 database exists), pre-floor DB v1–v2 opens destructively (no data carried over), and DB v3 onward migrates normally

## Key files
### Root — entry
- com/vayunmathur/appstore/MainActivity.kt
- com/vayunmathur/appstore/Route.kt
### data/ — catalog, providers, installer, security
- com/vayunmathur/appstore/data/CatalogRepository.kt
- com/vayunmathur/appstore/data/AppProvider.kt
- com/vayunmathur/appstore/data/AppModels.kt
- com/vayunmathur/appstore/data/AppDatabase.kt
- com/vayunmathur/appstore/data/AppStoreDatabaseRepository.kt
- com/vayunmathur/appstore/data/AppStoreDbBackupCodec.kt — backup codec: SQLCipher plaintext round-trip with the re-derivable CachedAppEntity catalogue stripped (repos and stamp pins survive)
- com/vayunmathur/appstore/platform/AppBackupAgent.kt — key/value BackupAgent (DB via the codec + appstore-settings DataStore; play_auth, all SharedPreferences and wear files excluded); raw DB excluded in res/xml/data_extraction_rules.xml on both channels
- com/vayunmathur/appstore/data/InstalledAppsRepository.kt
- com/vayunmathur/appstore/data/SettingsRepository.kt
- com/vayunmathur/appstore/data/UpdateCheckWorker.kt
- com/vayunmathur/appstore/data/FDroidRepository.kt
- com/vayunmathur/appstore/data/FDroidAppProvider.kt
- com/vayunmathur/appstore/data/FilteredRepoLookup.kt — cached `filtered.json` sidecar lookup for F-Droid and IzzyOnDroid mirrors (OS-pinned `TrustTier.FIRST_PARTY`, in-memory TTL cache, non-throwing JSON parser, graceful offline/404 fallback)
- com/vayunmathur/appstore/data/play/PlayRepository.kt — anonymous Play session cache (process-shared fresh-session reuse across foreground/background callers), persistence, cycling, and TV filtering
- com/vayunmathur/appstore/data/play/PlayStoreApi.kt — high-level Play details, search, top chart, home clusters, and purchase facade over [PlayDfeClient]
- com/vayunmathur/appstore/data/play/PlayDfeClient.kt — pure-Kotlin Google Play FDFE client (details, bulkDetails, search, getHomeStream, listTopChartItems, acquire/purchase/delivery)
- com/vayunmathur/appstore/data/play/PlayAuthClient.kt — Google Play checkin, device config upload, ToC/ToS acceptance, and session validity probe
- com/vayunmathur/appstore/data/play/PlayProtoCodec.kt — wire-exact pure-Kotlin protobuf encoder/decoder for Play checkin and FDFE payloads
- com/vayunmathur/appstore/data/play/PlayItemDecoder.kt — internal protobuf decoder for Play `Item`, `AppDetails`, `ListResponse`, and `SearchResponse` trees
- com/vayunmathur/appstore/data/play/PlayProtoWire.kt — bounds-checked pure-Kotlin protobuf wire reader/writer (varints, fixed32/64, LEN, proto2 groups)
- com/vayunmathur/appstore/data/play/PlayHeaders.kt — Play checkin and FDFE HTTP header builders
- com/vayunmathur/appstore/data/play/PlayModels.kt — serializable `PlayAuthData`, `PlayDeviceProfile`, `PlayApp`, `PlayFile`, `PlayStreamBundle`, `PlayException`, and `PlayTransport`
- com/vayunmathur/appstore/data/play/PlayHttpClient.kt — paced, retry-aware `PlayTransport` backed by `:library:network`'s `NetworkClient.execute`
- com/vayunmathur/appstore/data/play/AnonymousAuthRepository.kt — anonymous Play dispenser client over `NetworkClient.execute` with single-flight coalescing, `Retry-After` parsing, and shared 429/5xx exponential cooldown
- com/vayunmathur/appstore/data/play/DeviceInfoProvider.kt — bundled Pixel 9a profile (`res/raw/play_device_px_9a.properties`) and native device fallback
- com/vayunmathur/appstore/data/play/GsfVersionProvider.kt
- com/vayunmathur/appstore/data/play/EglExtensionProvider.kt
- com/vayunmathur/appstore/data/play/CertUtil.kt — installed-package SHA-1 certificate lookup and base64url-to-hex delivery hash decoder
- com/vayunmathur/appstore/data/installer/PlayDownloader.kt
- com/vayunmathur/appstore/data/installer/InstallCoordinator.kt
- com/vayunmathur/appstore/data/installer/SessionInstaller.kt
- com/vayunmathur/appstore/data/installer/InstallStatusReceiver.kt
- com/vayunmathur/appstore/data/installer/UnarchiveReceiver.kt — system `ACTION_UNARCHIVE_PACKAGE` restore (exported, provenance-guarded) + verdicts of our own archive/unarchive requests
- com/vayunmathur/appstore/data/security/InstallVerifier.kt
- com/vayunmathur/appstore/data/security/ApkCertificates.kt
- com/vayunmathur/appstore/data/security/SignedJarIndex.kt
- com/vayunmathur/appstore/data/security/SourceStamp.kt
- com/vayunmathur/appstore/data/security/TrustProfile.kt
- com/vayunmathur/appstore/data/PlayStoreLinks.kt
- com/vayunmathur/appstore/data/RestrictedPackages.kt
- com/vayunmathur/appstore/data/WatchFaces.kt — the Watch Faces visibility gate (`visible(enabled, watchConnected)`) every face surface consults, plus the repo's category label
- com/vayunmathur/appstore/data/WatchCatalogFilter.kt — pure watch-variant eligibility and watch-catalog filtering rules (Modern Apps in `WATCH_VARIANTS`, `WATCH_FACES`, or third-party `android.hardware.type.watch`)
- com/vayunmathur/appstore/data/VariantRepository.kt — watch/spatial/TV variant lookup and persisted verified package-set cache (signed variant-repo indexes, in-memory cache)
### intents/ — validated OpenAssistant contracts (read-only)
- com/vayunmathur/appstore/intents/SearchAppsIntent.kt
- com/vayunmathur/appstore/intents/GetUpdatesIntent.kt
- com/vayunmathur/appstore/intents/AppStoreAssistantBackend.kt — backend seam over `CatalogRepository.searchLocal`/`updatesFor` + the provider-side caps
### domain/ — pure ranking and classification (no Android)
- com/vayunmathur/appstore/domain/PermissionCatalog.kt — pure manifest-permission classifier, deduplicator, and tier sorter (`USER_DATA`, `CAPABILITY`, `NO_USER_DATA`, `OTHER`)
- com/vayunmathur/appstore/domain/SearchRanking.kt
- com/vayunmathur/appstore/domain/UnarchiveRequest.kt — archived-restore broadcast parsing + provenance decision (platform contract pinned in its doc)
### sync/ — wear sync (both sides)
- com/vayunmathur/appstore/sync/WearSyncManager.kt — phone side: catalog publish, InstallVerifier-checked APK staging, offer/stream, install requests
- com/vayunmathur/appstore/sync/WearLinkBridge.kt — watch side: catalog/offer/stream receive, watch-state publish, install results
- com/vayunmathur/appstore/sync/ConduitSyncTriggerReceiver.kt — phone-side scheduled push-sync receiver (CONDUIT permission; inert on watches)
- com/vayunmathur/appstore/sync/OpenOnPhoneReceiver.kt — watch "Open on phone" wake receiver (CONDUIT permission)
### platform/ — ViewModel + per-area ops
- com/vayunmathur/appstore/platform/AppArchiving.kt — API-35 app-archiving seam (`requestArchive`/`requestUnarchive`/status reporting, archived-state queries; gated, no-ops below API 35)
- com/vayunmathur/appstore/platform/FormFactor.kt — watch (`FEATURE_WATCH`) and TV (`FEATURE_LEANBACK` / `UI_MODE_TYPE_TELEVISION`) detection
- com/vayunmathur/appstore/platform/AppStoreViewModel.kt
- com/vayunmathur/appstore/platform/AppStoreUiContract.kt
- com/vayunmathur/appstore/platform/AppStoreHomeOps.kt
- com/vayunmathur/appstore/platform/AppStoreSearchOps.kt
- com/vayunmathur/appstore/platform/AppStoreDetailOps.kt
- com/vayunmathur/appstore/platform/AppStoreUpdateOps.kt
- com/vayunmathur/appstore/platform/AppStoreActionOps.kt
### ui/ — store pages
- com/vayunmathur/appstore/ui/AppStoreLoadingScreen.kt — stateless startup loading screen for `Route.Loading`
- com/vayunmathur/appstore/ui/HomePage.kt
- com/vayunmathur/appstore/ui/SearchPage.kt
- com/vayunmathur/appstore/ui/AppDetailPage.kt
- com/vayunmathur/appstore/ui/AppDetailHeader.kt
- com/vayunmathur/appstore/ui/AppDetailSections.kt
- com/vayunmathur/appstore/ui/AppPermissionsSection.kt — categorized phone/tablet permission breakdown with sensitivity pills, plain-English titles/descriptions, and raw manifest constants
- com/vayunmathur/appstore/ui/AppTrackersSection.kt — phone/tablet static DEX tracker scan breakdown (clean pill for 0 trackers, count pill + names/categories for detected trackers; omitted when unscanned)
- com/vayunmathur/appstore/ui/PermissionLabels.kt — `@StringRes` mappings for `PermissionTier` and `PermissionKind`
- com/vayunmathur/appstore/ui/tv/TvStorePermissionsSection.kt — categorized Android TV permission breakdown using `TvBadge` tier pills and 10-foot typography
- com/vayunmathur/appstore/ui/tv/TvStoreTrackersSection.kt — Android TV static DEX tracker scan breakdown using `TvBadge` status pills and 10-foot typography
- com/vayunmathur/appstore/ui/ScreenshotViewerScreen.kt — full-screen swipe/zoom screenshot viewer (`Route.Screenshots`)
- com/vayunmathur/appstore/ui/AppTile.kt
- com/vayunmathur/appstore/ui/AppComponents.kt
- com/vayunmathur/appstore/ui/AppMeta.kt
- com/vayunmathur/appstore/ui/LibraryPage.kt — merged Updates + installed-apps Library page (pending updates above a source-repo filter chip carousel with total per-repo counts that filters only the installed-apps list below, plus a Sources FAB pushing `Route.Sources`)
- com/vayunmathur/appstore/ui/SourcesPage.kt — pushed `Route.Sources` page opened from the Library FAB
- com/vayunmathur/appstore/ui/SourcesScreen.kt — stateless sources screen listing repos in `AppSource.PRIORITY` order with concise localized descriptions (no raw repo URLs) and a back-enabled top bar (previews/tests)
- com/vayunmathur/appstore/ui/dialogs/UninstallDialog.kt — `Route.UninstallDialog` content
- com/vayunmathur/appstore/ui/dialogs/TvUninstallDialog.kt — TV `UninstallDialog` content
### Watch experience (ui/ + platform/ + data/)
- com/vayunmathur/appstore/ui/WearMainActivity.kt — watch entry (WearShellActivity, `exported=false`)
- com/vayunmathur/appstore/platform/WearInstaller.kt — verified-APK PackageInstaller handoff (user confirmation required)
- com/vayunmathur/appstore/platform/InstallResultReceiver.kt — watch PackageInstaller verdicts (gated to watches)
- com/vayunmathur/appstore/data/WearStore.kt — watch catalog/phases/APK store

## Verify (this module only)
```
./gradlew :appstore:compileDevKotlin
./gradlew :appstore:lint
./gradlew :appstore:checkMetadata
```
