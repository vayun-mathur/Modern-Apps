# AGENTS.md — web/ (':web')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `web/` + allowed shared modules. Do not root-scan.

_Install: ./install web (dev by default)._
- Gradle: :web / dir: web/
- Package roots present: ui, data, domain, platform, intents
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :library:room, :library:image, :library:network, :library:xr
- Metadata: metadata_data/web.md (present)
- Rust: yes / screenshotTest: yes

## Overview
**Purpose:** Privacy browser — WebView with bundled-filter Shields (ad/tracker blocking), fingerprint randomization, per-site controls, PWA install, private tabs. User-host browsing uses a manual `network_security_config.xml` trusting system + user CAs (deliberate exception to narrow domain allowlists).
**Key features:**
- Shields engine (`platform/shields/`: request filter, WebView clients, JS injection, service-worker client) over the Rust core (`shields/ShieldsNative`) with `domain/shields/` URL cleaning; per-site panel + fingerprint controls
- Tabs with thumbnails, bookmarks/history/downloads, installed-site PWAs in a standalone `PwaActivity`, desktop-mode toggle
- The tab switcher never leaves the browser at zero tabs: closing the last tab (tile X, flick, or "Clear all tabs") replaces it with one fresh new tab; the grid insets its last row clear of the bottom navigation area
- Search engines are `SearchEngine` entries in `platform/BrowserState.kt`; "MA Search" (`SELF_HOSTED`) is selectable in every build and renders `GET https://api.maproj.org/api/search` results natively
- LAN safety policy (`domain/LanPolicy`, `LocalNetwork`) + per-site permissions/storage (`WebPermissions`, permission sheets)
- Direct system document picker (`domain/FilePickerAcceptTypes`, `platform/FileChooser`) for `<input type="file">` in both browser tabs and `PwaActivity`
- W3C WebUSB (`navigator.usb`), Hardware/Fugu Web APIs — WebSerial (`navigator.serial` with CDC-ACM/CP210x/CH340/FTDI/PL2303 drivers), WebHID (`navigator.hid`), Web Bluetooth (`navigator.bluetooth`), Web NFC (`window.NDEFReader`), and Web MIDI (`navigator.requestMIDIAccess`) — and Platform Capability Web APIs — Web Share (`navigator.share`/`canShare` with `FileProvider` file attachments), Screen Wake Lock (`navigator.wakeLock`), File System Access (`showOpenFilePicker`/`showSaveFilePicker`/`showDirectoryPicker` over Android SAF), Contact Picker (`navigator.contacts`, zero `READ_CONTACTS`), Web Notifications (`window.Notification` persisted in `SitePermission`), App Badging (`navigator.setAppBadge`/`clearAppBadge`), Shape Detection (`window.BarcodeDetector` via offline ZXing), and user-consented Async Clipboard (`navigator.clipboard`) — in secure contexts (`https://`, loopback) for both browser tabs and `PwaActivity`, with per-origin consent/picker sheets (`ui/WebUsbDevicePickerSheet`, `ui/WebHardwarePickerSheet`, `ui/WebApiConsentSheet`) and strict private-tab isolation
**Architecture / data-flow:** `ui/` chrome (omnibox, menu, tab switcher, panels) → `platform/WebViewModel` (+ split `Permissions`/`SiteData` helpers, `BrowserState`) → `data/WebRepository` over Room (bookmarks/history/tabs/favicons) + `platform/shields/ShieldsEngine` on the network path; `platform/ContentFilters` + `ThumbnailCapture` + `WindowLauncher` support.
**Entry points + reading order:** `Route` (`Loading`/`Browser` + sub-screens and dialogs) → `MainActivity.kt` (wires lazy `WebRepository` into `WebViewModelFactory` and renders `AppRoot` immediately without blocking on SQLCipher) → `Navigation.kt` (`rememberLoadingNavBackStack` on `WebViewModel.hasLoaded` → `ui/WebLoadingScreen.kt`; `hasLoaded` flips true on persisted tab/pref restore without waiting on sub-screen Room tables) → `ui/BrowserPage.kt` (renders live chrome immediately; non-private `WebViewBrowser` waits on `WebViewModel.hasLoadedShields` so per-site overrides are populated before `installFarbling` and `shouldInterceptRequest`) → `platform/WebViewModel.kt` (opens Room on `Dispatchers.IO`, prioritizes `ShieldSetting` before observing sub-screen tables behind their per-store `hasLoaded*` flows) → `platform/shields/ShieldsEngine.kt` → `domain/shields/UrlCleaner.kt`.
**Gotchas:**
- Backup/restore goes through `platform/AppBackupAgent` + `SqlCipherDbCodec`, never a raw copy of `web-browser-db` or `secure_prefs.xml`: the SQLCipher passphrase is wrapped by a non-exportable AndroidKeyStore key, so a raw restored database cannot be opened. `app_webview/` is excluded on both backup channels — its cookies are live session credentials and must not be transplanted; users sign in again after a restore
- `SYSTEM` trust bundle is intentional here (arbitrary user hosts) — do NOT "fix" it to a narrower bundle
- Shields filtering runs on the request path — regressions break all browsing; test with Shields on AND off
- PWA windows run outside the browser chrome (`PwaActivity` + `PwaHelper`); window-launch bugs live there, not in `BrowserPage`
- The omnibox is browser navigation chrome, not screen-level search: the read-only address pill (`BrowserChrome`) and the editable address field anchored to its suggestions overlay (`BrowserOmniboxEditor`) carry `// SCAFFOLD SEARCH EXCEPTION:` markers — do not migrate them to `ScaffoldSearch` (String-typed top-title filter field; it cannot host the pill's read-only display, the editor's `TextFieldValue` selection control/Uri IME navigation submit, or bottom docking)
- Dialogs are `Route` destinations (`NewFolderDialog`, `DeleteBookmarkDialog`, `DeleteFolderDialog`, `ClearHistoryDialog`, `CacheModeDialog`, `SearchEngineDialog`, `ClearBrowsingDataDialog`) with `DialogPage()` entries in `ui/WebDialogEntries.kt`; pages request them via callbacks (default: push the route) and never hold dialog state. Every `Route` leaf has a deterministic capture in `src/screenshotTest` (`<n>-<route-kebab>` in `MetadataPreviews`), rendered from stateless slices (`HistoryContent`, `DownloadsContent`, `InstalledSitesContent`, `SiteDataContent`, `SettingsContent`, `ShieldsContent`, `BookmarksScreen`) or the library dialog primitives

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity`'s `AppRoot` wraps `Navigation` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the browser UI renders in a spatial panel; everywhere else it renders directly, unchanged. The standalone `PwaActivity` is not wrapped.

## Key files
### Root — entry + navigation
- com/vayunmathur/web/MainActivity.kt
- com/vayunmathur/web/Navigation.kt
- com/vayunmathur/web/Route.kt
### data/ — Room (bookmarks/history/tabs/permissions) + preferences
- com/vayunmathur/web/data/WebPrefs.kt — single owner of `web_prefs.xml` (settings + serialized tabs) with per-key corruption recovery
- com/vayunmathur/web/data/WebDatabase.kt — `DB_NAME` + `webDbConfigs()` (backup passphrase config; mints the passphrase on a fresh restore target)
- com/vayunmathur/web/data/WebRepository.kt
- com/vayunmathur/web/data/Bookmark.kt
- com/vayunmathur/web/data/HistoryEntry.kt
- com/vayunmathur/web/data/InstalledSite.kt
- com/vayunmathur/web/data/TabThumbnailStore.kt
- com/vayunmathur/web/data/FaviconStore.kt
- com/vayunmathur/web/data/ShieldSetting.kt
- com/vayunmathur/web/data/SitePermission.kt
### intents/ — validated exported entry contracts
- com/vayunmathur/web/intents/BrowserLaunchIntent.kt — `parseMainIntent` / `extractMainExternalUrl` / `parsePwaIntent` validating exported `MainActivity` and `PwaActivity` intents (window id charset, `http(s)` URL extraction, sanitized PWA titles)
### domain/ + domain/shields/ — pure LAN policy + shields rules (no Android)
- com/vayunmathur/web/domain/FilePickerAcceptTypes.kt — pure MIME filter resolver for `<input type="file" accept="...">` (maps extensions to MIME types and falls back to `*/*` for unknown/binary types)
- com/vayunmathur/web/domain/LanPolicy.kt
- com/vayunmathur/web/domain/LocalNetwork.kt
- com/vayunmathur/web/domain/ShieldsSettings.kt
- com/vayunmathur/web/domain/WebUsbPolicy.kt — pure WebUSB secure-context gating, `USBDeviceFilter` matching, `bmRequestType` packing, and USB descriptor/BCD version helpers
- com/vayunmathur/web/domain/WebSerialDrivers.kt — pure USB-to-serial driver detection and register/signal encoders (CDC-ACM, CP210x, CH340/CH341, FTDI, PL2303)
- com/vayunmathur/web/domain/WebHidPolicy.kt — pure WebHID interface discovery, HID report descriptor parser, filter matching, and report framing
- com/vayunmathur/web/domain/WebBluetoothPolicy.kt — pure Web Bluetooth UUID canonicalization (16/32-bit + standard GATT aliases → 128-bit base UUID) and scan filter matching
- com/vayunmathur/web/domain/WebNfcCodec.kt — pure NFC Forum NDEF binary decoder/encoder for Web NFC records
- com/vayunmathur/web/domain/WebMidiPolicy.kt — pure Web MIDI message validation and SysEx enforcement
- com/vayunmathur/web/domain/shields/UrlCleaner.kt
- com/vayunmathur/web/domain/shields/ResourceTypes.kt
### platform/ + platform/shields/ — ViewModel, PWA, permissions, engine
- com/vayunmathur/web/platform/WebViewModel.kt
- com/vayunmathur/web/platform/WebViewModelFactory.kt
- com/vayunmathur/web/platform/AppBackupAgent.kt — stock-OS backup agent (`BaseBackupAgent` + `SqlCipherDbCodec`): carries the re-keyed database and `web_prefs`; `app_webview/` (cookies/cache/session state), `secure_prefs.xml`, the raw database files, `shields/` and `favicons/` are excluded in `res/xml/data_extraction_rules.xml` on both channels
- com/vayunmathur/web/platform/WebViewModelPermissions.kt
- com/vayunmathur/web/platform/WebViewModelSiteData.kt
- com/vayunmathur/web/platform/BrowserState.kt
- com/vayunmathur/web/platform/ContentFilters.kt
- com/vayunmathur/web/platform/WebPermissions.kt
- com/vayunmathur/web/platform/PermissionPrompt.kt
- com/vayunmathur/web/platform/ExternalIntents.kt
- com/vayunmathur/web/platform/FileChooser.kt — direct `ACTION_OPEN_DOCUMENT` picker contract (`FilePickerContract`) shared by `BrowserPage` and `PwaBrowser`
- com/vayunmathur/web/platform/PwaActivity.kt
- com/vayunmathur/web/platform/PwaHelper.kt
- com/vayunmathur/web/platform/WindowLauncher.kt
- com/vayunmathur/web/platform/ThumbnailCapture.kt
- com/vayunmathur/web/platform/WebUsbBridge.kt, WebUsbJs.kt, WebUsbSession.kt, WebUsbPermissionStore.kt — per-WebView W3C WebUSB bridge (`WebViewCompat.addWebMessageListener` + document-start polyfill), off-main-thread `UsbDeviceConnection` session, and per-origin grant store (ephemeral in private tabs)
- com/vayunmathur/web/platform/WebHardwareApiHost.kt, WebHardwarePermissionStore.kt, WebHardwarePrompts.kt, WebViewApiWiring.kt, WebSerialBridge.kt, WebSerialJs.kt, WebHidBridge.kt, WebHidJs.kt, WebBluetoothBackend.kt, WebBluetoothBridge.kt, WebBluetoothJs.kt, WebNfcBridge.kt, WebNfcJs.kt, WebMidiBridge.kt, WebMidiJs.kt — per-WebView W3C WebSerial, WebHID, Web Bluetooth, Web NFC, and Web MIDI bridges wired over `WebViewCompat.addWebMessageListener` with shared lifecycle and per-origin grant storage
- com/vayunmathur/web/platform/WebPlatformBridge.kt, WebPlatformJs.kt, WebPlatformLaunchers.kt, WebShareHelper.kt, WebWakeLockManager.kt, FileSystemAccessBridge.kt, WebContactsBridge.kt, WebNotificationsBridge.kt, WebBarcodeDetector.kt — per-WebView W3C Web Share (`FileProvider` in `res/xml/file_paths.xml`), ref-counted Screen Wake Lock, SAF File System Access, permissionless Contact Picker, Room-persisted Web Notifications + App Badging, offline ZXing `BarcodeDetector`, and user-consented Async Clipboard
- com/vayunmathur/web/platform/shields/ShieldsEngine.kt
- com/vayunmathur/web/platform/shields/ShieldsRequestFilter.kt
- com/vayunmathur/web/platform/shields/ShieldsWebViewClient.kt
- com/vayunmathur/web/platform/shields/ShieldsServiceWorkerClient.kt
- com/vayunmathur/web/platform/shields/ShieldsInjection.kt
- com/vayunmathur/web/platform/shields/InetHostResolver.kt
### shields/ — Rust bridge
- com/vayunmathur/web/shields/ShieldsNative.kt — JNI bridge into the filter core
### ui/ + ui/components/ — chrome, tabs, panels, settings
- com/vayunmathur/web/ui/WebLoadingScreen.kt — stateless `Route.Loading` surface keeping `BrowserChrome` (address/bottom bar) visible with disabled controls and scaffold refresh indication over a clean empty body
- com/vayunmathur/web/ui/BrowserPage.kt
- com/vayunmathur/web/ui/BrowserChrome.kt
- com/vayunmathur/web/ui/BrowserOmnibox.kt
- com/vayunmathur/web/ui/BrowserOmniboxEditor.kt
- com/vayunmathur/web/ui/BrowserMenu.kt
- com/vayunmathur/web/ui/BrowserOverlays.kt
- com/vayunmathur/web/ui/WebViewBrowser.kt
- com/vayunmathur/web/ui/WebViewClients.kt
- com/vayunmathur/web/ui/WebViewSettings.kt
- com/vayunmathur/web/ui/TabSwitcher.kt
- com/vayunmathur/web/ui/LinkContextMenu.kt
- com/vayunmathur/web/ui/BookmarksPage.kt
- com/vayunmathur/web/ui/HistoryPage.kt, HistoryContent.kt, DownloadsPage.kt, DownloadsContent.kt, InstalledSitesPage.kt, InstalledSitesContent.kt — page hosts + stateless screenshot slices (each gates its empty state on `WebViewModel`'s per-store `hasLoaded*` flow and shows scaffold `isRefreshing` while loading)
- com/vayunmathur/web/ui/PermissionSheets.kt, SiteDataContent.kt — permission sheets + stateless site-data slice (gates its empty state on `WebViewModel.hasLoadedSiteData`)
- com/vayunmathur/web/ui/SearchResultsPage.kt — MA Search sibling routes (`Route.SearchText/SearchImages/SearchNews` over one query, nested nav host under the Browser tab; per-kind fetch slots in `SearchKindStates`)
- com/vayunmathur/web/ui/SettingsPage.kt, SettingsContent.kt, ShieldsPanel.kt, ShieldsContent.kt — settings/shields hosts + stateless slices
- com/vayunmathur/web/ui/WebDialogEntries.kt — `DialogPage()` entries for the seven dialog routes
- com/vayunmathur/web/ui/WebUsbDevicePickerSheet.kt — bottom sheet listing matching USB devices for `navigator.usb.requestDevice()`
- com/vayunmathur/web/ui/WebHardwarePickerSheet.kt, WebApiConsentSheet.kt — bottom sheets for WebSerial/WebHID/Web Bluetooth device selection and Web NFC/MIDI per-origin consent
- com/vayunmathur/web/ui/components/SiteIcon.kt
- com/vayunmathur/web/ui/components/TabTile.kt

## Verify (this module only)
```
./gradlew :web:compileDevKotlin
./gradlew :web:lint
./gradlew :web:checkMetadata
```
