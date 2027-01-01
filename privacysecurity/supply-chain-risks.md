# Supply Chain Risks

Active external third-party servers, third-party software dependencies, and bundled third-party assets across Modern-Apps (`81` Android app APKs — `80` app modules including `:musichoarder` plus `:watch:wear` — plus `:communicate-dev` for dev builds).

---

## 1. External Third-Party Servers

Network fetches only — outbound browser/app intents, accepted deep-link hosts, XML namespaces, comments, and test fixtures are excluded.

All TLS trust and domain allowlists are enforced at the Android OS layer via build-generated `res/xml/network_security_config.xml` (`build-logic/src/main/kotlin/NetworkSecurityConfigGen.kt`, replacing the retired code-level `TrustBundle`):

- **Strict allowlisted apps** emit an empty `<base-config cleartextTrafficPermitted="false"><trust-anchors /></base-config>` (fail-closed) plus explicit `<domain-config>` entries pinned to `TrustTier.FIRST_PARTY` (ISRG Root X1/X2 + Google Trust Services Root R1–R4) and/or `TrustTier.STRIPE` (DigiCert Global Root G2).
- **Mixed apps** combine pinned `<domain-config>` entries for first-party / Stripe hosts with a `<base-config>` fallback (`STANDARD`, `SYSTEM`, or `ESIM`).
- Apps locked strictly to first-party hosts — including `:appstore` (`/api/play/*` proxy on `api.maproj.org` + R2 mirrors on `static.maproj.org`), `:fooddelivery` (UCP `/food/v1/*` proxy on `api.maproj.org` + `data.maproj.org`), `:openassistant` (`/api/search*` & `/api/search/read` proxy on `api.maproj.org` + `data.maproj.org`), `:passwords` (self-hosted caBLE v2 relay on `cable.brlyjgemzzwqb.org`), and `:securemail` (`mail.maemail.org` + `/api/mail/wkd` proxy on `api.maproj.org`) — make zero third-party HTTPS requests and are documented in `privacysecurity/apis.md`.

### Mandatory Third-Party Servers

These apps connect to third-party hosts during normal use with no per-service opt-in toggle.

| App | OS `networkSecurity` Policy | Third-Party Hosts | Purpose |
| :--- | :--- | :--- | :--- |
| **`taxi`** | `<base-config>` `STANDARD` + pinned `FIRST_PARTY` (`data.maproj.org`) & `STRIPE` (`api.stripe.com`) | `api.lyft.com`, `lyft.com`, `cn-geo1.uber.com`, `m.uber.com` (`*.uber.com` WebView auth/CDN), `api.stripe.com`, `payments.braintree-api.com` | Ride quotes, booking, Uber WebView sign-in, and Lyft card tokenization (Stripe / Braintree). |
| **`youpipe`** | Empty `<base-config>` + explicit `<domain-config>` (`FIRST_PARTY`) | `*.youtube.com` (`www.youtube.com`, `m.youtube.com`, `music.youtube.com`, `charts.youtube.com`, `suggestqueries-clients6.youtube.com`), `youtu.be`, `*.googlevideo.com`, `youtubei.googleapis.com`, `*.ytimg.com`, `*.ggpht.com`, `*.googleusercontent.com`, `*.gstatic.com`, `suggestqueries.google.com`, `www.google.com`, `jnn-pa.googleapis.com` | Video metadata, streams, captions, search suggestions, direct YouTube `iframe_api` / `base.js` player script fetches (decoded locally in pure Rust), and BotGuard attestation (`jnn-pa.googleapis.com`). |
| **`musichoarder`** | Empty `<base-config>` + explicit `<domain-config>` (`FIRST_PARTY`) | `music.youtube.com`, `www.youtube.com`, `youtube.com`, `m.youtube.com`, `youtu.be`, `youtubei.googleapis.com`, `*.googlevideo.com`, `*.googleusercontent.com`, `*.ytimg.com`, `*.ggpht.com` | YouTube Music (`WEB_REMIX`) search, album/playlist/artist browse, lyrics, direct adaptive audio stream resolution (`ANDROID_VR`/`IOS`/`TVHTML5`/cached `base.js` `WEB`), DASH chunked downloads, and album cover art. |

### Optional and User-Configured Third-Party Servers

External requests from these apps occur only after the user enables an opt-in source/toggle, signs into an account, initiates a card payment/checkout, opens a publisher URL, or configures a remote/plugin/peer.

| App | OS `networkSecurity` Policy | Trigger | Third-Party Hosts |
| :--- | :--- | :--- | :--- |
| **`maps`** | Empty `<base-config>` + explicit `<domain-config>` (`FIRST_PARTY`) | Opt-in Google Services toggle (OFF by default with first-launch consent dialog) | `www.google.com` (place enrichment, reviews, photometa), `maps.googleapis.com`, `streetviewpixels-pa.googleapis.com` (Street View), `*.googleusercontent.com` (place photos). |
| **`communicate` / `communicate-dev`** | `<base-config>` `SYSTEM` | Registering or signing into a messaging/calling line (Google Voice in release; Signal, WhatsApp, and carrier RCS in dev via `:communicate-dev`) | **Google Voice:** `clients6.google.com`, `voice.google.com`, `wss://web.voice.telephony.goog/websocket`<br>**Signal (`:communicate-dev`):** `chat.signal.org` / `wss://grpc.chat.signal.org`, `cdsi.signal.org`, `cdn.signal.org` / `cdn*.signal.org`, `storage.signal.org`, `sfu.voip.signal.org`, `signalcaptchas.org`<br>**WhatsApp (`:communicate-dev`):** `g.whatsapp.net` (Noise/TCP), `v.whatsapp.net`, `graph.whatsapp.com`, `mmg.whatsapp.net` / `mmg-fallback.whatsapp.net`, `web.whatsapp.com`<br>**RCS (`:communicate-dev`):** Carrier IMS PDN P-CSCF / MSRP endpoints when carrier RCS is enabled |
| **`email`** | `<base-config>` `SYSTEM` | Adding an IMAP/SMTP account | Preset providers: `imap.gmail.com`/`smtp.gmail.com`, `outlook.office365.com`/`smtp-mail.outlook.com` (`smtp.office365.com`), `imap.mail.yahoo.com`/`smtp.mail.yahoo.com`, `imap.aol.com`/`smtp.aol.com`, `imap.mail.me.com`/`smtp.mail.me.com`, `imap.fastmail.com`/`smtp.fastmail.com`; Microsoft OAuth (`login.microsoftonline.com`, `outlook.office.com`); or any user-entered IMAP/SMTP host. |
| **`games/chess`** | Empty `<base-config>` + explicit `<domain-config>` (`FIRST_PARTY`) | Signing into Lichess | `lichess.org` (OAuth + Board API). |
| **`web`** | Manual `network_security_config.xml` (`system` + `user` CAs, cleartext gated by `LanPolicy`) | User navigation or search | User-navigated websites and selected third-party search engine (`duckduckgo.com` default; selectable: `google.com`, `bing.com`, `search.brave.com`, `startpage.com`, `ecosia.org`, `qwant.com`; first-party MA Search on `api.maproj.org/api/search` is also selectable). |
| **`travel`** | Empty `<base-config>` + explicit `<domain-config>` (`FIRST_PARTY` for `api.maproj.org`; `STRIPE` for `api.stripe.com`) | Paying for a booking in the in-app card sheet | `api.stripe.com` via `:library:ui`'s Compose card sheet and `:library:network`'s `StripeClient` (3DS challenge WebView only mounts if Stripe returns `next_action.redirect_to_url`). |
| **`globalesim`** | Empty `<base-config>` + explicit `<domain-config>` (`FIRST_PARTY` for `api.maproj.org`, `static.maproj.org`; `STRIPE` for `api.stripe.com`) | Topping up eSIM credit by card | `api.stripe.com` via `:library:ui`'s Compose card sheet and `:library:network`'s `StripeClient` (3DS challenge WebView only mounts if Stripe returns `next_action.redirect_to_url`; crypto top-ups open a hosted checkout link externally in the browser). |
| **`shop`** | `<base-config>` `SYSTEM` + pinned `FIRST_PARTY` (`api.maproj.org`) | Initiating merchant checkout | UCP Embedded Checkout WebView loading the merchant's `continue_url` (and `shop.app` where applicable). |
| **`uniflix`** | `<base-config>` `SYSTEM` + pinned `FIRST_PARTY` (`api.maproj.org`, `static.maproj.org`) | Installing/invoking user JS plugins/addons or solving provider Arkose challenges | User-installed plugin/addon hosts (SSRF-guarded in `JsPluginEngine`) and provider-supplied Arkose hosts in `ArkoseChallengeDialog` WebView. |
| **`podcasts`** | `<base-config>` `SYSTEM` + pinned `FIRST_PARTY` (`api.maproj.org`, `static.maproj.org`) | Playing/downloading episode media, fetching external chapters/artwork, or subscribing to a private RSS/Atom URL | User/publisher audio, chapter JSON, artwork, and private RSS/Atom feed hosts. |
| **`news`** | `<base-config>` `SYSTEM` + pinned `FIRST_PARTY` (`static.maproj.org`) | Opening an article to read its full body | Publisher article host fetched directly on device (`Networking.fetchText`). |
| **`code`** | `<base-config>` `SYSTEM` | User Git clone / fetch / pull / push | User-configured HTTPS/HTTP Git remotes (e.g., GitHub, GitLab, Codeberg, self-hosted) over `libcode_git.so` + `NativeHttpBridge`. |
| **`backup`** | `<base-config>` `SYSTEM` | Configuring and running a remote WebDAV backup | User-configured WebDAV server URL. |
| **`euicc`** | `<base-config>` `ESIM` (`system` + GSMA RSP2 Root CI1) | Scanning/installing an eSIM LPA activation code | Carrier SM-DP+ server (GSMA RSP2 ES9+) specified in the activation code. |
| **`vpn`** | `blockAllPublicHttps()` (empty `<base-config>`) | Activating a user-imported WireGuard tunnel | Raw UDP packets to the user-imported WireGuard peer endpoint(s). |

---

## 2. Third-Party Software Dependencies and Bundled Assets

### Non-Google / Android / JetBrains JVM & Android Dependencies

Outside Google (`com.android.*`, `androidx.*`, `com.google.*` — protobuf, ZXing, libphonenumber, Brotli, `apksig`) and JetBrains (`org.jetbrains.kotlin*`, `org.jetbrains.kotlinx*`):

- **Runtime Android libraries (`:communicate` and `:communicate-dev` only):**
  - **`org.signal:libsignal-android`** (`0.101.2`, dev variant via `:communicate-dev` only) — Signal protocol implementation and compiled-in CDSI enclave identity (`MRENCLAVE`). Resolved from `https://build-artifacts.signal.org/libraries/maven/` scoped to `includeGroup("org.signal")`. Crypto/protocol ops run in `SignalCryptoIsolatedService` (`android:isolatedProcess="true"`) under `IsolatedWorker` seccomp, while CDSI networking runs in `SignalNetProcessService` (`android:process=":signal_net"`).
  - **`org.signal:ringrtc-android`** (`2.72.1`, `:communicate` + `:communicate-dev`) — Signal's native WebRTC calling engine for Google Voice, WhatsApp, and Signal call interoperability. Runs in a dedicated `android:process=":webrtc"` process (`WebRtcProcessService`).
- **Test-only and build-time-only tools (host JVM only):**
  - **`org.robolectric:robolectric`** (`4.18.1`), **`org.mockito:mockito-core`** (`5.25.0`) — unit tests.
  - **`dev.detekt`** (`2.0.0-alpha.6`), **`org.jlleitschuh.gradle.ktlint`** (`14.2.0`), **`com.github.ben-manes.versions`** (`0.66.0`) — Gradle build plugins.

### Third-Party Rust Crates

Workspace `Cargo.lock` is audited with `deny.toml` (`cargo deny --config deny.toml check advisories bans licenses sources`) against RustSec, explicit TLS-library bans (`openssl`, `openssl-sys`, `native-tls`), crates.io-only source enforcement, and an explicit SPDX license allowlist (`Apache-2.0`, `BSD-2-Clause`, `BSD-3-Clause`, `IJG`, `ISC`, `MIT`, `MPL-2.0`, `Unicode-3.0`, `Zlib`). Notable shipped crate families by risk, size, or licensing:

- **Hardware FFI / OS / JNI:** `ash` (Vulkan), `glow` (GLES), `libc`, `jni`/`jni-sys`, `glam`.
- **Cryptography & E2EE protocols:** `fips203` (ML-KEM), `fips204` (ML-DSA), `openmls*` (RFC 9420 MLS for RCS in `:communicate-dev`), `pgp` (rPGP OpenPGP RFC 9580 in `:library:e2ee-openpgp` for `:securemail`), `keepass` (KDBX4 for `:passwords`), RustCrypto primitives (`aes`, `aes-gcm`, `aes-gcm-siv`, `chacha20poly1305`, `sha2`, `sha3`, `hmac`, `hkdf`, `curve25519-dalek`, `x25519-dalek`, `ed25519-dalek`, `p256`, `subtle`), and vendored Apache-2.0 `third_party/betocore` (Nearby/Quick Share crypto).
- **Content filtering & document/media codecs:** `adblock` (Brave Shields engine in `:web`, MPL-2.0 file-level copyleft), `lopdf`, `hayro`, `hayro-jbig2`, `hayro-jpeg2000`, `ttf-parser`, `fax`, `jpeg-decoder`, `jpeg-encoder`, `png`, `tiff`, `flate2` (pure-Rust `miniz_oxide` backend), `ruzstd`, `zstd`, `quick-xml`.
- **Host-only tooling:** `ureq` (`scripts/networklocation/wps_harvest`) and `mimalloc` (`scripts/maps/mamaps_build`, `scripts/networklocation/geodb_build`) are used exclusively in host-side build/harvest scripts.

### Bundled Third-Party Assets

- **On-device ML weights** (`photos`, `camera`, `library/ocr`, `rewind`, `speech`, `translate`, `openassistant`, `games/chess`, `youpipe`): Pinned by upstream revision and SHA-256 via `scripts/ml/fetch_*.py` and `scripts/ml/fetch_and_convert.sh` (provenance in each module's `src/main/assets/**/README.md`). `:speech` bundles **Supertonic 3** under an **OpenRAIL** use-restricted license.
- **Android Auto GAL credential** (`auto/protocol/src/main/assets/gal/`): Embedded Google GAL leaf/key/root for head-unit projection interoperability (`GalCredential.kt`); expires `2027-03-31` and cannot be renewed.

---

## 3. Guardrails for New External Hosts or Dependencies

1. **Maven & catalog scope:** `settings.gradle.kts` enforces `FAIL_ON_PROJECT_REPOS`; third-party Maven repositories must be content-scoped (`includeGroup(...)`), and all Gradle artifacts must be declared in `gradle/libs.versions.toml` under `GOOGLE / ANDROID / JETBRAINS` or `THIRD PARTY`.
2. **Rust crate bar:** Shipped Android Rust dependencies must build as pure Rust, comply with workspace `Cargo.toml` lints (`unsafe_code = "deny"`, `unwrap_used = "deny"`, `expect_used = "deny"`, `panic = "deny"`, `indexing_slicing = "deny"`), pass `cargo deny --config deny.toml check advisories bans licenses sources`, and pass `python3 scripts/verify_seccomp_binaries.py`.
3. **External server bar:** Every networked app must route HTTP/WS traffic through a single public `network.Networking` entry point over `:library:network`'s `NetworkClient` with the narrowest `networkSecurity { ... }` OS-level `network_security_config.xml` allowlist, gate optional external services behind explicit user opt-in, and document every external host in Section 1 in the same commit.
