# Supply Chain Risks

Authoritative inventory of external network endpoints and third-party software dependencies across all 81 Modern-Apps modules (80 Android app APKs plus `:communicate-dev`, excluding resource-only `:watch-faces-*` APKs).

> **Hardening-wave status:** Part A reflects the audited `src/main` network surface of every app in the repository. Part B documents the verified post-hardening dependency state across `main` (including merged `feat/watch-rust-tls`, `feat/seccomp-ioctl`, and `feat/reduce-own-rust-unsafe`) and the remaining active hardening branches (`feat/appstore-own-play`, `feat/remove-sqlcipher`, `feat/isolate-signal-webrtc`, `feat/rust-transitive-unsafe`, and native Compose Stripe REST checkout).

---

## Part A: External Third-Party Servers

Network fetches only — outbound browser/app intents, accepted deep-link hosts, XML namespaces, comments, and test fixtures are excluded. First-party hosts (`*.maproj.org`, `*.maemail.org`, `vayunmathur.com`, and legacy `findfamily.cc`) are summarized separately in [First-Party Servers](#first-party-servers).

### Mandatory Third-Party Servers

These apps connect to third-party hosts during normal use with no per-service opt-in toggle.

| App | `TrustBundle` | Third-Party Hosts | Purpose |
| :--- | :--- | :--- | :--- |
| **`taxi`** | `STANDARD` | `api.lyft.com`, `cn-geo1.uber.com`, `m.uber.com`, `api.stripe.com`, `payments.braintree-api.com` | Ride quotes, booking, and Lyft card tokenization (Stripe / Braintree). |
| **`fooddelivery`** | `STANDARD` | `api.deliverycollective.com`, `api.stripe.com` (plus bank 3DS challenge host only if Stripe returns `next_action.redirect_to_url`) | Restaurant catalog and order placement; card checkout runs via the native Compose Material 3 card sheet + pure-Kotlin Stripe REST client (`POST /v1/payment_methods` + `POST /v1/payment_intents/{id}/confirm` over `:library:network`, zero `js.stripe.com` card form). |
| **`youpipe`** | `FIRST_PARTY` + per-request system/standard trust | `www.youtube.com`, `m.youtube.com`, `music.youtube.com`, `charts.youtube.com`, `youtu.be`, `*.googlevideo.com`, `youtubei.googleapis.com`, `i.ytimg.com`, `yt3.ggpht.com`, `suggestqueries.google.com`, `suggestqueries-clients6.youtube.com`, `api.pipepipe.dev`, `jnn-pa.googleapis.com`, `vimeo.com` | Video metadata/streams/captions/search suggestions, PipePipe decoder/player + PO token service (`api.pipepipe.dev`), BotGuard attestation (`jnn-pa.googleapis.com`), and Vimeo playback. DeArrow/thumbnail proxy uses first-party `api.maproj.org`. |

### Optional and User-Configured Third-Party Servers

These apps emit **zero** third-party traffic on launch or during default offline/first-party operation. External requests occur only after the user explicitly enables a source/toggle, signs into an account, initiates a card payment/checkout, opens a publisher URL, scans a QR code, or adds a remote/plugin/peer.

| App | `TrustBundle` | Trigger | Third-Party Hosts |
| :--- | :--- | :--- | :--- |
| **`maps`** | `FIRST_PARTY` default (`useSystemTrust = true` on Google paths) | Opt-in Google Services toggle (OFF by default with first-launch consent dialog) | `www.google.com` (place enrichment, reviews, photometa), `maps.googleapis.com`, `streetviewpixels-pa.googleapis.com` (Street View). Search, ambient pins, routing, traffic, transit, and tiles are OSM / first-party (`data.maproj.org`, `api.maproj.org`). |
| **`appstore`** | `STANDARD` | Opt-in Sources settings (only first-party `MODERN_APPS`, `PROPRIETARY`, and `WATCH_FACES` on `static.maproj.org` are enabled by default) | **F-Droid:** `f-droid.org/repo`, `verification.f-droid.org/verified.json`<br>**IzzyOnDroid:** `apt.izzysoft.de/fdroid/repo`, `codeberg.org/IzzyOnDroid/rbtlog/...`, `codeberg.org/bg443/rbtlog/...`<br>**Play Store:** `auroraoss.com/api/auth` (anonymous token dispenser), Google Play DFE/CDN (`android.clients.google.com`, `play.google.com`, `*.gvt1.com`)<br>**Accrescent:** `repo.accrescent.app`, `appstore-api.accrescent.app` (unary gRPC over HTTP/2) |
| **`communicate` / `communicate-dev`** | `STANDARD` | Registering or signing into a messaging/calling line | **Signal:** `chat.signal.org` (WS + REST), `cdsi.signal.org`, `cdn.signal.org` / `cdn*.signal.org`, `storage.signal.org`, `sfu.voip.signal.org`, `signalcaptchas.org`<br>**Google Voice:** `clients6.google.com`, `voice.google.com`, `wss://web.voice.telephony.goog/websocket`<br>**WhatsApp:** `g.whatsapp.net` (Noise/TCP), `v.whatsapp.net`, `graph.whatsapp.com`, `mmg.whatsapp.net` / `mmg-fallback.whatsapp.net`, `web.whatsapp.com`<br>**RCS:** Carrier IMS PDN P-CSCF / MSRP endpoints when carrier RCS is enabled |
| **`email`** | `SYSTEM` | Adding an IMAP/SMTP account | Preset providers: `imap.gmail.com`/`smtp.gmail.com`, `outlook.office365.com`/`smtp-mail.outlook.com`, `imap.mail.yahoo.com`/`smtp.mail.yahoo.com`, `imap.aol.com`/`smtp.aol.com`, `imap.mail.me.com`/`smtp.mail.me.com`, `imap.fastmail.com`/`smtp.fastmail.com`; Microsoft OAuth (`login.microsoftonline.com`, `outlook.office.com`); or any user-entered custom IMAP/SMTP host. |
| **`securemail`** | `FIRST_PARTY` default (system trust for external WKD) | Composing to an external non-`@maemail.org` recipient | RFC 7929 Web Key Directory lookups on `openpgpkey.<domain>` and `<domain>/.well-known/openpgpkey/...`. Primary mail relay is first-party `wss://mail.maemail.org/mail/ws`. |
| **`games/chess`** | `STANDARD` | Signing into Lichess | `lichess.org` (OAuth + Board API). Local engine and puzzles are 100% offline. |
| **`web`** | `SYSTEM` | User navigation or search | User-navigated websites and selected search engine (`duckduckgo.com` default; selectable: `google.com`, `bing.com`, `search.brave.com`, `startpage.com`, `ecosia.org`, `qwant.com`, or first-party `MA Search` on `api.maproj.org/api/search`). |
| **`travel`** | `FIRST_PARTY` (booking API) | Paying for a booking in the in-app card sheet | `api.stripe.com` via the native Compose Material 3 card sheet + pure-Kotlin Stripe REST client (`POST /v1/payment_methods` + `POST /v1/payment_intents/{id}/confirm` over `:library:network`, zero `js.stripe.com`); locked-down 3DS redirect WebView only if Stripe returns `next_action.redirect_to_url`. Flight/stays search uses first-party `api.maproj.org`. |
| **`globalesim`** | `FIRST_PARTY` (storefront API) | Topping up eSIM credit by card | `api.stripe.com` via the same native Compose Material 3 card sheet + pure-Kotlin Stripe REST client as `travel` (plus 3DS redirect WebView only on `next_action.redirect_to_url`). Rate catalog and account endpoints use first-party `static.maproj.org` / `api.maproj.org`; optional NOWPayments crypto links open externally in the browser. |
| **`shop`** | `FIRST_PARTY` (search/cart/image proxy) | Initiating merchant checkout | Hardened UCP Embedded Checkout WebView loads the merchant's `continue_url` (and `shop.app` where applicable) for payment. All search, product, image, and order-status API calls are proxied through first-party `api.maproj.org/shop/v1/*`. |
| **`uniflix`** | `STANDARD` | Installing and invoking user JS plugins/addons or solving provider Arkose challenges | User-installed plugin/addon hosts (SSRF-guarded in `JsPluginEngine`) and provider-supplied Arkose hosts in the host-confined `ArkoseChallengeDialog` WebView. TMDB catalog and artwork proxy through first-party `api.maproj.org/api/tmdb`. |
| **`podcasts`** | `FIRST_PARTY` default (`useSystemTrust = true` for external URLs) | Playing/downloading episode media, fetching external chapters/artwork, or subscribing to a private RSS/Atom URL | User/publisher audio, chapter JSON, artwork, and private RSS/Atom feed hosts (zero `User-Agent`). Catalog, feeds, and the 853k-feed offline FTS5 search index come exclusively from first-party `static.maproj.org/podcasts/v1/`. |
| **`news`** | `SYSTEM` | Opening an article to read its full body | Publisher article host fetched directly on device for local HTML extraction (`Networking.fetchText`). Merged feed sync is exclusively first-party (`static.maproj.org/news/v2/news.bin` / `v1/news.json`). |
| **`openassistant`** | `FIRST_PARTY` default (`useSystemTrust = true` for `web_read`) | Model/user calling `web_read` or `web_read_result` | Target public `http(s)` web page fetched on device with SSRF/LAN blocking, 5-hop validated redirects, and a 2 MiB cap. Gemma 4 inference runs on device; models download from `data.maproj.org`; `web_search` queries first-party `api.maproj.org/api/search`. |
| **`wallet`** | `STANDARD` | User-triggered live flight status refresh on a boarding pass | Fallback to `opensky-network.org/api/states/all` (route-bounded ADS-B query) when first-party `api.maproj.org/api/travel/flight-status` returns no structured status. Never called at startup; passes and loyalty cards are 100% offline. |
| **`code`** | `SYSTEM` | User Git clone / fetch / pull / push | User-configured HTTPS/HTTP Git remotes (e.g., GitHub, GitLab, Codeberg, self-hosted) over `libcode_git.so` + `NativeHttpBridge`. Editor and local Git are 100% offline. |
| **`backup`** | `SYSTEM` | Configuring and running a remote WebDAV backup | User-configured WebDAV server URL. |
| **`euicc`** | `ESIM` | Scanning/installing an eSIM LPA activation code | Carrier SM-DP+ server (GSMA RSP2 ES9+) specified in the user's activation code. |
| **`passwords`** | `FIRST_PARTY` | Scanning a cross-device FIDO2 passkey QR code (caBLE v2) | Assigned caBLE v2 tunnel server (`wss://cable.ua5v.com/cable/new/...` default Google relay, `cable.auth.com` Apple relay, or QR-encoded domain). Vault, autofill, passkeys, and KDBX sync are otherwise 100% offline. |
| **`vpn`** | `FIRST_PARTY` (`OfflineAware` only) | Activating a user-imported WireGuard tunnel | Raw UDP packets to the user-imported WireGuard peer endpoint(s). |

### First-Party Servers

First-party infrastructure is operated under `maproj.org`, `maemail.org`, `vayunmathur.com`, and legacy `findfamily.cc`:

- **Canonical endpoints:** `api.maproj.org` (relays, proxies, weather, currency, search, travel, shop, eSIM), `static.maproj.org` (Cloudflare R2 static mirrors for F-Droid-format app repos, news snapshots, podcast catalog/index, weather bundles, eSIM rates), `data.maproj.org` (offline map `.mamaps`/`.pmtiles` archives, recipes SQLite+FTS5 archive, ML models, geocoder/WPS databases), `education.maproj.org` (lesson videos), `ota.maproj.org` (MAOS OTA updates), `git.maproj.org` (manual user-uploaded rageshake reports at `/rageshake`, translation portal at `/translate`), and `mail.maemail.org` (SecureMail PGP relay).
- **First-party-only networked apps (zero third-party servers):** `calculator`, `education`, `everysync`, `findfamily`, `games/voxels`, `networklocation`, `office`, `photos` (basemap tiles via `:library:map`), `recipes` (host-pinned to `data.maproj.org` + SHA-256), `translate`, `updater`, `watch` (bootstrap repo on `static.maproj.org`; watch pairing is local LAN ADB TLS), and `weather` (`api.maproj.org/wx/v1` + `static.maproj.org/wx/v1/` — zero direct Open-Meteo or NWS traffic from devices).
- **Zero-internet and LAN-only apps:** All remaining apps either hold no `INTERNET` permission (including explicit `tools:node="remove"` on `camera`, `music`, `notes`, and `rewind`; `books`, `pdf`, `speech`, `astronomy`, `calendar`, `clock`, `contacts`, `emergency`, `files`, `flashcards`, `health`, `keyboard`, `launcher`, `logviewer`, `measure`, `parentalcontrols`, `rageshake`, `recorder`, `screentime`, `setupwizard`, `things`, `todo`, `tuner`, and all offline games) or use `INTERNET` strictly for local LAN / Wi-Fi Direct peer sockets (`auto`, `cast`, `games/hub`, `games/kart`, `home`, `remote`, `share`).
- **`TrustBundle.FIRST_PARTY` pin model:** Every first-party request uses `:library:network`'s `TrustBundle.FIRST_PARTY`, which trusts only **6 bundled DER root certificates** in `library/network/src/main/assets/ca/` covering Cloudflare Universal SSL (`ISRG Root X1`, `ISRG Root X2`, and `Google Trust Services Root R1–R4`). Trust initialization (`BundledTrust`) is lazy on `Dispatchers.IO` and **fails closed** with `IllegalStateException` if the keystore cannot be constructed — platform and user-installed CAs are never admitted for `FIRST_PARTY` requests.

---

## Part B: Third-Party Software Supply Chain

### Removed in the Hardening Wave

The following third-party libraries and C/C++ native dependencies are removed across the hardening wave (either already merged on `main` or landing via the remaining active hardening branches) and replaced by in-tree memory-safe Kotlin/Rust or OS primitives:

| Removed Dependency | Modules Affected | Replacement | Status |
| :--- | :--- | :--- | :--- |
| `org.eclipse.jgit` | `:code` | Pure-Rust `#![forbid(unsafe_code)]` Git engine (`code_git` / `libcode_git.so`, Smart HTTP v1 via `NativeHttpBridge`) | Landed on `main` |
| `com.squareup.okhttp3:okhttp` | `:library:network`, `:library:everysync-core`, `:desktop:passwords` | Pure-Kotlin RFC 9113 HTTP/2 multiplexing + RFC 7541 HPACK + TLS ALPN pool (`PooledHttpEngine`) and `StdlibRelayClient` | Landed on `main` |
| `com.dylibso.chicory` | `:uniflix` | Removed (unused WASM host) | Landed on `main` |
| `io.github.dokar3:quickjs-kt` (`libquickjs.so`) | `:uniflix`, `:youpipe` | Pure-Rust `#![forbid(unsafe_code)]` JS plugin engine (`uniflix_js` / `libuniflix_js.so`); dead dep removed from `:youpipe` | Landed on `main` |
| `net.java.dev.jna:jna` | `:library:everysync-core` (desktop JVM) | Official JDK 25 Panama Foreign Function & Memory API (`java.lang.foreign`) | Landed on `main` |
| `io.grpc:*` (`grpc-okhttp`, `grpc-protobuf-lite`, `grpc-stub`, `grpc-kotlin-stub`, `grpc-inprocess`, `protoc-gen-grpc-*`) | `:appstore` | Pure-Kotlin unary gRPC-over-HTTP/2 client (`GrpcHttp2Client`) on `:library:network` | Landed on `main` |
| `org.conscrypt:conscrypt-android` (`libconscrypt_jni.so`, ~2.7 MB C++ BoringSSL) | `:watch` | Pure-Rust `#![forbid(unsafe_code)]` sans-I/O RFC 8446 TLS 1.3 + RFC 5705 exporter (`watch_tls` / `libwatch_tls.so`), live-verified against OpenSSL 3.5.10 `s_server -tls1_3` | Landed on `main` (`02a2fe49b`) |
| Vendored C `om-file-format-sys` & 10 C `tree-sitter-*` grammars | `:weather`, `:code` | Pure safe Rust `.om` decoder (`weather/src/main/rust/src/om/`) and pure-Rust 10-language highlighter (`code/src/main/rust/`) | Landed on `main` |
| Dead catalog entries (`ktor`, `sqldelight`, `ravif`, `cc`) | `gradle/libs.versions.toml`, `Cargo.toml` | Removed | Landed on `main` |
| `openjp2` (482 `unsafe` sites) + 11 high-`unsafe` / unnecessary Rust crates (`zerocopy`, `parking_lot`, `eyre`, `constant_time_eq`, `either`, `tracing`, `duplicate`, `typed-builder`, `bitfield-struct`, `smallvec`, `hashbrown`) | `:pdf`, `:vpn`, `:games:voxels`, `:networklocation`, `:library:e2ee-openpgp` | `#![forbid(unsafe_code)]` `hayro-jpeg2000` (zero runtime deps) + stdlib / safe explicit byte-slice parsers | Landed on `main` |
| `com.stripe:stripe-android` (+ transitive OkHttp & `kotlin-parcelize-runtime`) | `:fooddelivery`, `:globalesim`, `:travel` | Lean native Compose Material 3 card sheet + pure-Kotlin Stripe REST client (`POST /v1/payment_methods` + `POST /v1/payment_intents/{id}/confirm` over `:library:network`, zero `js.stripe.com` card entry; 3DS redirect WebView only on `next_action.redirect_to_url`) | Active wave |
| `com.auroraoss:gplayapi` | `:appstore` | Own pure-Kotlin Google Play DFE client | Active wave (`feat/appstore-own-play`) |
| `net.zetetic:sqlcipher-android` (`libsqlcipher.so`) | `:library:room` (all Room apps) | Android OS `androidx.sqlite:sqlite-framework` + verified one-time SQLCipher v4 migrator (also removes `ALLOW_MLOCK` seccomp exception) | Active wave (`feat/remove-sqlcipher`) |

### Remaining Non-Google / Android / JetBrains Dependencies (Post-Hardening State)

Outside of Google (`com.android.*`, `androidx.*`, `com.google.*` — protobuf, ZXing, libphonenumber, Brotli, `apksig`) and JetBrains (`org.jetbrains.kotlin*`, `org.jetbrains.kotlinx*`), the post-hardening JVM/Android dependency footprint is minimal:

1. **Runtime Android libraries (only `:communicate` / `:communicate-dev`):**
   - **`org.signal:libsignal-android`** (`0.101.x`) — Signal protocol implementation and compiled-in CDSI enclave identity (`MRENCLAVE`). Resolved exclusively from `https://build-artifacts.signal.org/libraries/maven/` content-scoped to `includeGroup("org.signal")`. Isolated in an `android:isolatedProcess="true"` service under `IsolatedWorker` seccomp (see `privacysecurity/attack-surface.md`).
   - **`org.signal:ringrtc-android`** (`2.72.x`) — Signal's WebRTC calling engine (irreplaceable for Signal call interoperability). Isolated in a dedicated `android:process=":webrtc"` process.
2. **Minor JVM / test-only / build-time-only tools:**
   - **`net.sf.kxml:kxml2`** (`2.3.0`) — tiny pure-Java XML pull parser.
   - **`org.robolectric:robolectric`** & **`org.mockito:mockito-core`** — host JVM unit tests only; never packaged in APKs.
   - **`dev.detekt`**, **`org.jlleitschuh.gradle.ktlint`**, **`com.github.ben-manes.versions`** — build-time Gradle plugins only; never packaged in APKs.

### Third-Party Rust Crates Summary

- **Zero C/C++ (`cc`) crates** are compiled into any shipped Android `.so` library (verified via `cargo tree`; the only C code in the repository is standalone ESP32 firmware under `firmware/`).
- **Zero Rust HTTP or TLS client crates** ship in any Android `.so` (`ureq` is restricted to host-side build/harvest scripts). Native Rust crates reach the network exclusively through `library/jni-http` → `NativeHttpBridge` → `:library:network`, ensuring one pinned TLS stack across the entire repository.
- **Automated monitoring:** `deny.toml` (`cargo deny check advisories bans licenses sources`) audits the workspace `Cargo.lock` against RustSec and enforces an explicit minimal SPDX license allowlist (`Apache-2.0`, `BSD-2-Clause`, `BSD-3-Clause`, `IJG`, `ISC`, `MIT`, `MPL-2.0`, `Unicode-3.0`, `Zlib`).
- **Remaining unavoidable crate families:**
  - *Hardware FFI / OS / JNI:* `ash` (Vulkan), `glow` (GLES), `libc`, `jni`/`jni-sys`, `glam`, `memmap2` (`pdf_render` and `map_renderer` zero-copy file ranges).
  - *Cryptography & E2EE protocols:* `fips203` (ML-KEM), `fips204` (ML-DSA), `openmls*` (RFC 9420 MLS for RCS), `pgp` (rPGP OpenPGP RFC 9580 for `:securemail`), `keepass` (KDBX4 for `:passwords`), RustCrypto primitives (`aes`, `aes-gcm`, `aes-gcm-siv`, `chacha20poly1305`, `sha2`, `sha3`, `hmac`, `hkdf`, `curve25519-dalek`, `x25519-dalek`, `ed25519-dalek`, `p256`, `subtle`), and vendored Apache-2.0 `third_party/betocore` (Nearby/Quick Share crypto).
  - *Content filtering & document/media codecs:* `adblock` (Brave Shields engine in `:web`, MPL-2.0 file-level copyleft), `lopdf`, `hayro`, `hayro-jbig2`, `hayro-jpeg2000`, `ttf-parser`, `fax`, `jpeg-decoder`, `jpeg-encoder`, `png`, `tiff`, `flate2`, `ruzstd`, `quick-xml`.

### Bundled Non-Code Assets with Notable Provenance or Licensing

- **On-device ML weights** (`photos`, `camera`, `speech`, `translate`, `openassistant`, `games/chess`): Pinned by upstream revision and SHA-256 via `scripts/ml/fetch_*.py` and `scripts/ml/fetch_and_convert.sh` (see each module's `src/main/assets/**/README.md`). Notably, `:speech` bundles **Supertonic 3** under an **OpenRAIL** use-restricted license inside the APK, and `:networklocation` builds its offline WPS stores from the in-tree `scripts/networklocation/wps_harvest` crate.
- **Android Auto GAL credential** (`auto/protocol/src/main/assets/gal/`): Embedded Google GAL leaf/key/root extracted for head-unit projection interoperability (see `auto/protocol/.../GalCredential.kt`; expires `2026-12-09` and cannot be renewed by us).

---

## Policy and Guardrails for New Dependencies or External Servers

1. **Repository & catalog discipline:** `settings.gradle.kts` enforces `FAIL_ON_PROJECT_REPOS`. Never declare repositories in module build files. Every Maven repository outside Google and Maven Central must be strictly content-scoped (`includeGroup(...)`). All Gradle artifacts live in `gradle/libs.versions.toml` under explicit `GOOGLE / ANDROID / JETBRAINS` vs `THIRD PARTY` headers.
2. **Prefer in-tree or shared modules:** Reuse existing `:library:*` modules or write focused pure-Kotlin / pure-Rust implementations before introducing any third-party dependency. Never add a library that pulls transitive OkHttp, BouncyCastle, or native C/C++ `.so` code.
3. **Rust supply-chain bar:** New Android Rust dependencies must compile with zero C/`cc` build scripts, respect workspace lints (`unsafe_code = "deny"`, `unwrap_used = "deny"`, `expect_used = "deny"`, `panic = "deny"`, `indexing_slicing = "deny"`), pass `cargo deny --config deny.toml check advisories bans licenses sources`, and pass `python3 scripts/verify_seccomp_binaries.py` with zero hard-denied imports, `syscall()` sites, or inline `svc`/`syscall` instructions.
4. **External server bar:** Every app that touches the network must route all HTTP/WS calls through one public `network.Networking` entry point over `:library:network`'s `NetworkClient` with the narrowest `TrustBundle` (`FIRST_PARTY` whenever possible), send zero project-identifying `User-Agent` headers, gate optional external services behind explicit user opt-in, and document every external host in Part A of this file in the same commit.
