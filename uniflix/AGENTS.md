# AGENTS.md — uniflix/ (':uniflix')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `uniflix/` + allowed shared modules. Do not root-scan.

_Install: ./install 9 uniflix (release by default)._
- TV banner: `android:banner="@drawable/tv_banner"` on the application and on `ui.tv.TvMainActivity` (Modern-Apps banner family PNGs in `drawable-xhdpi`/`drawable-xxhdpi`: shared #17191F background, amber accent chip with the dark `movie` launcher-icon symbol, white "Uniflix" wordmark); phone icons are unchanged.
- Gradle: :uniflix / dir: uniflix/
- Package roots present: ui, data, domain, platform
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :library:tv, :library:network, :library:image, :library:room, media3 exoplayer/hls/dash, datastore-preferences, quickjs-kt, chicory-runtime
- Metadata: metadata_data/uniflix.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** TMDB catalog browser (trending/top-rated/search, watchlist, lists,
resume) with playback supplied by user-installed Stremio-style URL addons. Ships
with no provider and no secrets — with zero addons the app is catalog-only and
Watch/Detail link to the addon manager.
**Key features:**
- Addon manager: add-by-URL, enable/disable, default star, priority ordering, per-addon settings, error badges
- `StreamProvider` is the single player-facing contract; `PluginRegistry` resolves default-first then priority fallbacks
- Pure-HTTP addon protocol subset: `manifest.json` + `GET {base}/stream/{type}/{id}.json` with `tmdb:` ids
- Installable JS plugins (`.js` import): QuickJS runtime + generic host (`__ufetch` via NetworkClient, `__uwasm_*` via Chicory, `__uaesgcm_open`, `__uaescbc_seal`, `__urand`, `__usha256`, `__uhmac_sha256`, `__udrm_widevine_keyrequest`, `__uwv_provide`/`__uwv_encrypt`/`__uwv_decrypt`/`__uwv_sign`/`__uwv_verify`/`__uwv_close` (CDM CryptoSession, keys never leave the CDM), `__usaveconfig`); sync-only contract, WASM travels inside the plugin file. `__ufetch` is HTTPS-only to public hosts (loopback/private/link-local/local names rejected), response headers merge case-variant names (first-seen name wins, values newline-joined) and responses/bodies over 8 MiB are rejected; WASM is capped at 8 live instances / 8 MiB per module and allocation; `__udrm_widevine_keyrequest` returns both a streaming key request (`keyRequest`, KEY_TYPE_STREAMING) and a distinct provision request (`provisionRequest`), plus `duid`/`sessionId`/`securityLevel` (maintained plugins use only `keyRequest`), serialized on one lock with the CDM session kept open in the host for `__uwv_*` crypto until `__uwv_close`, and fails cleanly where no Widevine CDM exists. A plugin whose `resolve()` re-logs in can persist the refreshed session via `__usaveconfig(json)` mid-call or a string-valued `session` field on its resolve result; `JsStreamProvider` forwards both to its `onSaveConfig` callback, which every host caller supplies: `AddonsViewModel` (sign-in and health probe) and `RegistryFactory.AllInstalled` (Detail playback) wire it to `AddonConfigSaver`, a per-addon serialized read-merge-write into the encrypted Room config (current stored config re-read at write time, blank keys dropped, saves for a deleted addon dropped, no config value logged). A plugin only persists a refreshed session when it actually emits one of those two saves — merely mutating its in-memory config copy inside `resolve()` is lost
- `VideoSource` carries optional DRM terms (`drm.licenseUrl`/scheme/headers) and stream `headers`; the player applies them as a Media3 Widevine `DrmConfiguration` (licence still acquired by the platform CDM), shares one HTTP data-source factory between media and licence requests, and merges the stream headers under the licence headers so provider session auth reaches both; a recognised `.mpd`/`.m3u8`/`.ism` suffix is pinned as the MediaItem MIME type and playback failures are mapped from the Media3 error code plus any buried HTTP status to provider-actionable text and JS plugins return them as `licenseUrl`/`drmScheme`/`licenseHeaders`/`headers` (plus optional `subtitles`, which no maintained plugin returns). Maintained plugins live in `plugins/` (setup guide, failure texts and contract in `plugins/README.md`): `plugins/paramountplus.js`, `plugins/max.js`, `plugins/disneyplus.js`, `plugins/netflix.js` — each signing in with the viewer's username/password (Netflix additionally needs the user-set `appKey`/`appId`/`appKeyVersion` JSON keys and the `viewableId` field, and cannot play titles yet), taking the catalog title from `args.title` only (no plugin takes a TMDB key), and surfacing server error text or a named plugin mapping of it; Paramount+ does a form login + Topaz/Irdeto playback session (anonymous Topaz session-token endpoint when no cookie and no credentials are saved, so free/clear titles play without sign-in), Max signs Bolt HMAC in pure JS (anonymous Bolt token -> labs feature-flags `config-hmac` key -> HMAC-signed login; Arkose challenge, when demanded, is surfaced and cannot be completed), Disney+ runs a MyDisney GraphQL password login + DSS device-grant exchange, and Netflix (experimental) runs ESN/Widevine entity auth + MSL master/user auth with CDM-encrypted MSL headers/payload chunks (65536-byte request chunks, sequence-ordered GZIP-aware response reassembly, master-token and user-id-token renewal each adopted and persisted via `__usaveconfig` after the playback response (so an unplayable licence-only reply still leaves a correct saved session) and via the resolve `session` field, MSL error envelopes surfaced as the server's errorcode/errormsg) into a `licensedManifest` call (per-viewable `viewableId` from addon config as a bare id or a netflix.com/title/<id> URL) that returns no separate licence URL
- JS plugins may define `login(config)`: `__ufetch` responses expose headers (incl. `set-cookie`), the addon detail screens (phone and TV; JS addons) offer username/password fields + Sign in, and `AddonsViewModel.signInAddon` runs `login()` and merges the returned session map into the addon config; plugins can also sign in lazily inside `resolve()`. A JS sign-in or health-probe failure stores the plugin's own error text (credentials redacted, 280-char cap) verbatim in `lastError` — shown persistently on the list card/detail, not only in the transient message — while URL-addon failures keep the generic friendly mapping. Signed-in state is derived from saved session keys (`isAddonSignedIn`/`ADDON_SESSION_KEYS` in `AddonsViewModel.kt`: cookie/token/master-token family), shown on phone and TV list cards and detail screens; Sign out (`signOutAddon`) clears only those session keys, keeping credentials and user-set options. Re-importing a `.js` file with the same plugin id replaces its source in place (config, enabled state, priority and dbId preserved) and reports "Updated". Netflix addons get a labelled `viewableId` field on both detail screens, wired into the same config JSON that Save settings persists
**Architecture / data-flow:** `ui/` (Home→Detail→Watch, AddonsScreen/AddonDetailScreen) → `platform/` (`DetailViewModel` resolves via `RegistryFactory.AllInstalled`, `AddonsViewModel` owns install/order toggles + `addJsPlugin`) -> (`data/` (`AddonStreamProvider` HTTP impl, `JsStreamProvider`/`JsPluginEngine` JS impl, `UniflixRepository` over Room v3 `AddonEntity` with `kind`/`jsSource`) with pure `domain/` (`AddonManifest` validation, `JsPluginManifest` parsing, `PluginRegistry` ordering). `Navigation`: a bottom navigation bar (shared `BottomNavBar` in `MainNavigation`'s bottomBar slot) switches the top-level tabs `Home`/`Movies`/`Series`/`Lists`/`ContinueWatching` (History) as sibling destinations; `Search` (field rendered as the top app bar via the scaffold `search` parameter)/`Detail`/`Watch`/`Addons`/`AddonDetail(dbId)`/`AddAddonDialog` are pushed routes without the bar. The TV graph (`ui/tv/TvRoute`) mirrors this with its own `AddAddonDialog`. Stateless bodies (`DetailContent`, `ListsContent`, `ContinueWatchingContent`, `AddonDetailContent`, `AddonsContent`) back the route screenshot captures in `src/screenshotTest`. The TV watch server/subtitle/quality pickers stay local to the live player (see the `DIALOG LOCAL EXCEPTION` in `ui/tv/TvWatch.kt`).
**Entry points + reading order:** `Route` (`Home` / `Movies` / `Series` / `Search` / `Detail` / `Watch` / `Lists` / `ContinueWatching` / `Addons` / `AddonDetail` / `AddAddonDialog`) → `MainActivity.kt` → `Navigation.kt` → `platform/AddonsViewModel.kt` + `platform/DetailViewModel.kt` → `domain/PluginRegistry.kt` + `data/AddonStreamProvider.kt`.
**Gotchas:**
- Manifest `resources` accepts Stremio string-or-object forms; only `stream` for movie/series validates
- URL addons enforce HTTPS except loopback/private (dev); remote `http://` is rejected as `InsecureUrl`
- `UniflixDatabase` is v3, with `Migration(1,2)` adding `AddonEntity` and `Migration(2,3)` adding `kind`/`jsSource`; default addon id lives in DataStore, ordering in Room priority
- No pre-fetched licence handoff exists, and none is sound to add: a plugin-obtained licence response (Netflix's `licenseResponseBase64`) is bound to the CDM session that issued the challenge, the host bridge closes that session and releases the CDM before `resolve()` returns, and the player (`rememberWatchPlayerState`, shared by phone and TV) builds only a Media3 `DrmConfiguration` (licence URI/headers) from `VideoSource.drm` over the default media-source factory — ExoPlayer then opens its own CDM session and runs its own licence exchange, and Media3 offers no injection point for a response minted for a different, closed session (carrying a live CDM session through the serializable `VideoSource` is not one either). A DRM plugin is therefore playable only when it returns a licence URL the player's own CDM session can query; Netflix's `licensedManifest` returns none, so Netflix stays unplayable from a JS plugin until its flow yields such a URL
- Private `personal/uniflix_strem/` keeps the native Strem provider + hardcoded TMDB key — never copy those into `uniflix/`
- Backup: `platform/AppBackupAgent` (declared in the manifest) carries the DB via `SqlCipherDbCodec` (plaintext in the payload, re-encrypted on restore) + the `uniflix_addons` DataStore; the raw `uniflix-db` file and `secure_prefs.xml` are excluded in `data_extraction_rules.xml` — the wrapped passphrase is device-bound, so a raw restored DB cannot be opened
- Security model (accepted-by-design risks): an installed JS plugin is user-chosen trusted code — it receives its own addon's username/password and can send them to any public HTTPS host it chooses, so install only plugins whose source the viewer trusts; the host bounds the blast radius, not the trust. `__ufetch` is HTTPS-only and rejects loopback/private/link-local/CGNAT/local-name hosts, but a public hostname resolving to a private address (DNS rebinding) is not blocked. Plugin errors are surfaced verbatim except every secret-bearing stored config value (credentials, cookies, tokens, assertions, HMAC/API keys) is redacted before the text reaches `lastError`, resolve errors, or logs. Config saves from plugins are bounded (64 entries, 128-char keys, 256K-char values, no prototype-named keys) and can never overwrite `username`/`password`. CDM sessions opened in a call are closed when the call returns (plugin `__uwv_close` or host cleanup, max 4 open per call); plugins receive the Widevine `securityLevel` and device-unique id because Netflix MSL entity auth requires them. The platform backup payload above contains streaming passwords/tokens in plaintext inside the payload (the on-device DB stays SQLCipher-encrypted) so credentials migrate to a new device; disabling Android backup for the app opts out. Embedded plugin constants (`at` key/secret, DSS client/API keys, project ids) are public identifiers shipped in the official apps, never viewer secrets; the only app-to-third-party user data is the catalog title/year the keyless TMDB proxy supplies to `resolve()`

## Key files
### Root — entry + navigation
- com/vayunmathur/uniflix/MainActivity.kt
- com/vayunmathur/uniflix/Navigation.kt
- com/vayunmathur/uniflix/Route.kt
### domain/ — pure addon protocol + resolution order (no Android)
- com/vayunmathur/uniflix/domain/StreamProvider.kt — player contract both plugin kinds implement
- com/vayunmathur/uniflix/domain/PluginRegistry.kt — default-first, priority fallback ordering
- com/vayunmathur/uniflix/domain/AddonManifest.kt — manifest parse + validate
- com/vayunmathur/uniflix/domain/AddonModels.kt — tmdb: id mapping, stream→VideoSource
- com/vayunmathur/uniflix/domain/MediaModels.kt — catalog media models
- com/vayunmathur/uniflix/domain/JsPluginManifest.kt — JS plugin header + wasm section parse
### data/ — HTTP provider, JS engine, Room, prefs
- com/vayunmathur/uniflix/data/AddonStreamProvider.kt — URL addon as StreamProvider
- com/vayunmathur/uniflix/data/JsPluginEngine.kt — QuickJS + Chicory host, sync-only contract
- com/vayunmathur/uniflix/data/JsStreamProvider.kt — JS plugin as StreamProvider
- com/vayunmathur/uniflix/data/AddonEntity.kt — installed-addon entity + DAO
- com/vayunmathur/uniflix/data/UniflixDatabase.kt — Room v3 + Migration(1,2) + Migration(2,3)
- com/vayunmathur/uniflix/data/UniflixRepository.kt — singleton incl. addon flows
- com/vayunmathur/uniflix/data/AddonPrefs.kt — default addon id (DataStore)
- com/vayunmathur/uniflix/data/TmdbApi.kt, TmdbImageUrl.kt, UniflixTransport.kt — keyless TMDB proxy client, image URLs, NetworkClient bridge (`NetworkClientBridge`)
### platform/ — ViewModels
- com/vayunmathur/uniflix/platform/DetailViewModel.kt — registry injection + RegistryFactory
- com/vayunmathur/uniflix/platform/AddonsViewModel.kt — manager state, sign-in/sign-out, `AddonConfigSaver`
- com/vayunmathur/uniflix/platform/HomeViewModel.kt, BrowseViewModel.kt, SearchViewModel.kt, ListsViewModel.kt — catalog tab state
- com/vayunmathur/uniflix/platform/AppBackupAgent.kt — platform backup via SqlCipherDbCodec + uniflix_addons DataStore
### ui/ — catalog + manager
- com/vayunmathur/uniflix/ui/AddonsScreen.kt — manager list host (pushes `Route.AddAddonDialog`)
- com/vayunmathur/uniflix/ui/AddonDetailScreen.kt — per-addon settings host
- com/vayunmathur/uniflix/ui/AddonDetailContent.kt, ListsContent.kt, ContinueWatchingContent.kt, DetailContent.kt — stateless screenshot slices (Detail notes are a host-supplied slot)
- com/vayunmathur/uniflix/ui/AddonCredentialFields.kt — username/password sign-in fields (wide side-by-side or stacked) with autofill content types, used by AddonDetailContent
- com/vayunmathur/uniflix/ui/AddonDialogEntries.kt — `DialogPage()` entry for `Route.AddAddonDialog`
- com/vayunmathur/uniflix/ui/tv/TvAddonDialogEntries.kt — `DialogPage()` entry for `TvRoute.AddAddonDialog`
- com/vayunmathur/uniflix/ui/AddonsContent.kt, AddonCard.kt — manager list body + signed-in badge
- com/vayunmathur/uniflix/ui/WatchPlaybackMapping.kt — licence/stream header merge, DRM config, playback failure mapping
- com/vayunmathur/uniflix/ui/WatchPlayerState.kt, WatchScreen.kt, WatchRoute.kt — player state shared by phone and TV
- com/vayunmathur/uniflix/ui/tv/TvAddonDetail.kt, TvAddons.kt — TV addon detail/list (sign-in, viewableId, .js import parity with phone)
- com/vayunmathur/uniflix/ui/tv/TvAddonDetailContent.kt — stateless TV addon detail body (screenshot slice of TvAddonDetailPage); its Settings JSON field is a multiline `TvTextField` (`singleLine = false`, 5–10 lines, Enter inserts a newline, BACK ends editing back to the field pill), while the password field stays single-line and masked

## Verify (this module only)
```
./gradlew :uniflix:compileDevKotlin
./gradlew :uniflix:lint
./gradlew :uniflix:metadata
```
