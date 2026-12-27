# AGENTS.md — apple/FindFamily (FindFamily for iOS)

SwiftUI iOS app (adaptive iPhone bottom panel and iPad sidebar layout), bundle `cc.findfamily.app.1`, team `M42H545N93`, iOS 18+. Android counterpart: `findfamily/` (same relay protocol, same PQC formats). One app, two shells: canonical behaviour in `docs/findfamily-spec.md`, shared logic in `library/findfamily-core`; this shell implements pair-ID sender auth, no-show alerts and waypoint-arrival toggles to that spec. The Swift FIPS 203/204 PQC stays until the Rust XCFramework link lands (conformance-tested).

## Layout
- `Package.swift`: SwiftPM library target `FindFamily` rooted at `FindFamilyiOS/` (xtool requires a library product), depending on the local pure-Swift package `LocationCore/`.
- `LocationCore/`: pure-Swift 6 package `FindFamilyLocationCore` (Foundation-only, zero CoreLocation/UIKit dependencies, unit-testable on Linux and macOS) containing the deterministic location state machine and policies: `FixPolicy`, `MovementDetector`, `WifiAnchorPolicy` (stationary Wi-Fi BSSID anchor indoor drift suppression + 3-fix mobile-AP escape hatch), `LocationPolicy` (adaptive modes + stationary `CLCircularRegion` exit geofence sizing + `ForcedFixPolicy`), `WaypointMembershipPolicy`, `PublishCadencePolicy`, `IngestSequencing`, `UploadOutbox`, and `LocationEngine`.
- `FindFamilyiOS/Location/`: thin iOS platform adapters over `FindFamilyLocationCore`:
  - `LocationService.swift` — single `CLLocationManager` + `CLLocationUpdate.liveUpdates(.default)` (active/burst only) + `CLBackgroundActivitySession` / `CLServiceSession(.always)` + stationary `CLCircularRegion` exit geofence + `BGAppRefreshTask` (`cc.findfamily.app.1.location-refresh`) + `NWPathMonitor` reconnect flush and `NEHotspotNetwork.fetchCurrent()` Wi-Fi BSSID observation + sharing/waypoint-CRUD/power observers.
  - `LocationEnricher.swift` — serialized self, peer-batch, and saved-place CRUD place enrichment with 1.2x hysteresis, specificity tie-breaking, 50 m reverse-geocode reuse throttling (`MKReverseGeocodingRequest` on iOS 26+, `CLGeocoder` fallback), and dwell-time preservation on rename.
  - `LocationPublishPipeline.swift` — deduplicated outbound publishing, persisted coalescing `UploadOutbox` with bounded exponential backoff, atomic timer & accuracy-aware arrival auto-toggles, and no-show sweeps.
  - `LocationInboundPipeline.swift` — `PairAuth` sender pinning, source allowlist, `FixPolicy` WGS84/100 m gate, +5 min clock-skew clamping, `IngestSequencing` per-sender folding, and UWB envelope routing.
- `xtool.yml`: bundle id, `infoPath`, `entitlementsPath`, and `assetCatalog.compiledDir` (only in the `vayun-mathur/xtool` fork).
- `FindFamilyiOS/Info.plist`: no `$(...)` build settings and no version keys; xtool fills in the bundle keys. Declares `UIBackgroundModes` (`location`, `fetch`) and `BGTaskSchedulerPermittedIdentifiers` (`cc.findfamily.app.1.location-refresh`).
- `FindFamilyiOS/FindFamily.entitlements`: Enhanced Security + hardware memory tagging (MIE / EMTE) opt-in (`com.apple.security.hardened-process`, `enhanced-security-version-string` `"2"`, `hardened-heap`, `dyld-ro`, `platform-restrictions-string` `"2"`, `checked-allocations` in enforcing mode without `soft-mode`). Requires the Enhanced Security capability on the App ID in Apple Developer Portal for device/App Store provisioning profiles. Wi-Fi anchor drift suppression calls `NEHotspotNetwork.fetchCurrent()`, which safely returns `nil` without the `com.apple.developer.networking.wifi-info` entitlement; enable the **Access WiFi Information** capability on the App ID in Apple Developer Portal before adding `com.apple.developer.networking.wifi-info` to this entitlements file so iOS activates BSSID anchoring automatically.
- `Resources/`: `Assets.car` + loose icon PNG + `assets-partial-Info.plist`, built from `FindFamilyiOS/Assets.xcassets`.
- `FindFamilyiOS/Crypto/PQCStubs.c` is excluded from the build (unreferenced; documents the future Rust PQC link).

## Rules
- Versions come only from root `version.txt`. Never hand-edit `CFBundleVersion` / `CFBundleShortVersionString`.
  `scripts/stamp-version.sh <plist>` writes `CFBundleVersion` from line 1 and `CFBundleShortVersionString` from line 2 with `major + 10` (`v2.7.1` -> `12.7.1`, `v2.6.11b` -> `12.6.11`, `v3.0.0` -> `13.0.0`) on the release builder, keeping App Store versions strictly above `4.1`.
- After any change to `Assets.xcassets`, run `scripts/assets.sh compile` on a Mac and commit `Resources/`.
  The release builder runs `scripts/assets.sh check` and fails if the catalog is stale.
- No `.xcodeproj` is committed. For Xcode, open `Package.swift` directly or run `xtool dev generate-xcode-project`
  (the generated project is gitignored).
- Never commit signing material or App Store Connect keys.

## Verify
```
swift test --package-path LocationCore                                                             # Linux / Mac unit tests (pure Swift 6 location state machine)
xcodebuild -scheme FindFamily -destination 'generic/platform=iOS' build CODE_SIGNING_ALLOWED=NO   # Mac
xtool dev build                                                                                    # Linux / Mac with the fork
```

## Release
The maproj release pipeline (`../location_share_server/scripts/release-build-ios.sh`) runs after the Android release:
stamp version -> assets check -> `xtool dev build --configuration release --distribution app-store --ipa`
-> `xtool dist upload` -> `xtool dist submit` (creates the App Store version, attaches the build, submits for review).
