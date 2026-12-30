# Supply Chain Risks

Active external third-party servers, third-party software dependencies, and bundled third-party assets across Modern-Apps (`80` Android app APKs plus `:communicate-dev`).

---

## 1. External Third-Party Servers

Network fetches only — outbound browser/app intents, accepted deep-link hosts, XML namespaces, comments, and test fixtures are excluded.

### Mandatory Third-Party Servers

These apps connect to third-party hosts during normal use with no per-service opt-in toggle.

| App | `TrustBundle` | Third-Party Hosts | Purpose |
| :--- | :--- | :--- | :--- |
| **`taxi`** | `STANDARD` | `api.lyft.com`, `cn-geo1.uber.com`, `m.uber.com`, `api.stripe.com`, `payments.braintree-api.com` | Ride quotes, booking, and Lyft card tokenization (Stripe / Braintree). |
| **`fooddelivery`** | `STANDARD` | `api.deliverycollective.com`, `api.stripe.com` (plus bank 3DS challenge host when Stripe returns `next_action.redirect_to_url`) | Restaurant catalog, order placement, and card checkout via `:library:ui`'s Compose card sheet and `:library:network`'s `StripeClient` against `api.stripe.com`, with a 3DS redirect WebView when required. |
| **`youpipe`** | `FIRST_PARTY` + per-request system/standard trust | `www.youtube.com`, `m.youtube.com`, `music.youtube.com`, `charts.youtube.com`, `youtu.be`, `*.googlevideo.com`, `youtubei.googleapis.com`, `i.ytimg.com`, `yt3.ggpht.com`, `suggestqueries.google.com`, `suggestqueries-clients6.youtube.com`, `api.pipepipe.dev`, `jnn-pa.googleapis.com`, `vimeo.com` | Video metadata, streams, captions, search suggestions, PipePipe decoder/player + PO token service (`api.pipepipe.dev`), BotGuard attestation (`jnn-pa.googleapis.com`), and Vimeo playback. |

### Optional and User-Configured Third-Party Servers

External requests from these apps occur only after the user enables an opt-in source/toggle, signs into an account, initiates a card payment/checkout, opens a publisher URL, scans a QR code, or configures a remote/plugin/peer.

| App | `TrustBundle` | Trigger | Third-Party Hosts |
| :--- | :--- | :--- | :--- |
| **`maps`** | `FIRST_PARTY` default (`useSystemTrust = true` on Google paths) | Opt-in Google Services toggle (OFF by default with first-launch consent dialog) | `www.google.com` (place enrichment, reviews, photometa), `maps.googleapis.com`, `streetviewpixels-pa.googleapis.com` (Street View). |
| **`appstore`** | `STANDARD` | Opt-in Sources settings | **F-Droid:** `f-droid.org/repo`, `verification.f-droid.org/verified.json`<br>**IzzyOnDroid:** `apt.izzysoft.de/fdroid/repo`, `codeberg.org/IzzyOnDroid/rbtlog/...`, `codeberg.org/bg443/rbtlog/...`<br>**Play Store:** `auroraoss.com/api/auth` (anonymous token dispenser), Google Play DFE/CDN (`android.clients.google.com`, `play.google.com`, `*.gvt1.com`)<br>**Accrescent:** `repo.accrescent.app`, `appstore-api.accrescent.app` (unary gRPC over HTTP/2) |
| **`communicate` / `communicate-dev`** | `STANDARD` | Registering or signing into a messaging/calling line | **Signal:** `chat.signal.org` (WS + REST), `cdsi.signal.org`, `cdn.signal.org` / `cdn*.signal.org`, `storage.signal.org`, `sfu.voip.signal.org`, `signalcaptchas.org`<br>**Google Voice:** `clients6.google.com`, `voice.google.com`, `wss://web.voice.telephony.goog/websocket`<br>**WhatsApp:** `g.whatsapp.net` (Noise/TCP), `v.whatsapp.net`, `graph.whatsapp.com`, `mmg.whatsapp.net` / `mmg-fallback.whatsapp.net`, `web.whatsapp.com`<br>**RCS:** Carrier IMS PDN P-CSCF / MSRP endpoints when carrier RCS is enabled |
| **`email`** | `SYSTEM` | Adding an IMAP/SMTP account | Preset providers: `imap.gmail.com`/`smtp.gmail.com`, `outlook.office365.com`/`smtp-mail.outlook.com`, `imap.mail.yahoo.com`/`smtp.mail.yahoo.com`, `imap.aol.com`/`smtp.aol.com`, `imap.mail.me.com`/`smtp.mail.me.com`, `imap.fastmail.com`/`smtp.fastmail.com`; Microsoft OAuth (`login.microsoftonline.com`, `outlook.office.com`); or any user-entered IMAP/SMTP host. |
| **`securemail`** | `FIRST_PARTY` default (system trust for external WKD) | Composing to an external non-`@maemail.org` recipient | RFC 7929 Web Key Directory lookups on `openpgpkey.<domain>` and `<domain>/.well-known/openpgpkey/...`. |
| **`games/chess`** | `STANDARD` | Signing into Lichess | `lichess.org` (OAuth + Board API). |
| **`web`** | `SYSTEM` | User navigation or search | User-navigated websites and selected search engine (`duckduckgo.com` default; selectable: `google.com`, `bing.com`, `search.brave.com`, `startpage.com`, `ecosia.org`, `qwant.com`). |
| **`travel`** | `FIRST_PARTY` (booking API) | Paying for a booking in the in-app card sheet | `api.stripe.com` via `:library:ui`'s Compose card sheet and `:library:network`'s `StripeClient`, plus a 3DS redirect WebView when Stripe returns `next_action.redirect_to_url`. |
| **`globalesim`** | `FIRST_PARTY` (storefront API) | Topping up eSIM credit by card | `api.stripe.com` via `:library:ui`'s Compose card sheet and `:library:network`'s `StripeClient`, plus a 3DS redirect WebView when Stripe returns `next_action.redirect_to_url`. |
| **`shop`** | `FIRST_PARTY` (search/cart/image proxy) | Initiating merchant checkout | UCP Embedded Checkout WebView loading the merchant's `continue_url` (and `shop.app` where applicable). |
| **`uniflix`** | `STANDARD` | Installing/invoking user JS plugins/addons or solving provider Arkose challenges | User-installed plugin/addon hosts (SSRF-guarded in `JsPluginEngine`) and provider-supplied Arkose hosts in `ArkoseChallengeDialog` WebView. |
| **`podcasts`** | `FIRST_PARTY` default (`useSystemTrust = true` for external URLs) | Playing/downloading episode media, fetching external chapters/artwork, or subscribing to a private RSS/Atom URL | User/publisher audio, chapter JSON, artwork, and private RSS/Atom feed hosts. |
| **`news`** | `SYSTEM` | Opening an article to read its full body | Publisher article host fetched directly on device (`Networking.fetchText`). |
| **`openassistant`** | `FIRST_PARTY` default (`useSystemTrust = true` for `web_read`) | Model/user calling `web_read` or `web_read_result` | Target public `http(s)` web page fetched on device (SSRF/LAN blocked, 5-hop validated redirects, 2 MiB cap). |
| **`wallet`** | `STANDARD` | User-triggered live flight status refresh on a boarding pass | Fallback to `opensky-network.org/api/states/all` (route-bounded ADS-B query) when first-party flight-status returns no structured status. |
| **`code`** | `SYSTEM` | User Git clone / fetch / pull / push | User-configured HTTPS/HTTP Git remotes (e.g., GitHub, GitLab, Codeberg, self-hosted) over `libcode_git.so` + `NativeHttpBridge`. |
| **`backup`** | `SYSTEM` | Configuring and running a remote WebDAV backup | User-configured WebDAV server URL. |
| **`euicc`** | `ESIM` | Scanning/installing an eSIM LPA activation code | Carrier SM-DP+ server (GSMA RSP2 ES9+) specified in the activation code. |
| **`passwords`** | `FIRST_PARTY` | Scanning a cross-device FIDO2 passkey QR code (caBLE v2) | Assigned caBLE v2 tunnel server (`wss://cable.ua5v.com/cable/new/...` default Google relay, `cable.auth.com` Apple relay, or QR-encoded domain). |
| **`vpn`** | `FIRST_PARTY` (`OfflineAware` only) | Activating a user-imported WireGuard tunnel | Raw UDP packets to the user-imported WireGuard peer endpoint(s). |

---

## 2. Third-Party Software Dependencies and Bundled Assets

### Non-Google / Android / JetBrains JVM & Android Dependencies

Outside Google (`com.android.*`, `androidx.*`, `com.google.*` — protobuf, ZXing, libphonenumber, Brotli, `apksig`) and JetBrains (`org.jetbrains.kotlin*`, `org.jetbrains.kotlinx*`):

- **Runtime Android libraries (`:communicate` and `:communicate-dev` only):**
  - **`org.signal:libsignal-android`** (`0.101.x`) — Signal protocol implementation and compiled-in CDSI enclave identity (`MRENCLAVE`). Resolved from `https://build-artifacts.signal.org/libraries/maven/` scoped to `includeGroup("org.signal")`. Runs in an `android:isolatedProcess="true"` service under `IsolatedWorker` seccomp (see `privacysecurity/attack-surface.md`).
  - **`org.signal:ringrtc-android`** (`2.72.x`) — Signal's native WebRTC calling engine for Signal call interoperability. Runs in a dedicated `android:process=":webrtc"` process.
- **JVM library:**
  - **`net.sf.kxml:kxml2`** (`2.3.0`) — pure-Java XML pull parser.
- **Test-only and build-time-only tools (host JVM only):**
  - **`org.robolectric:robolectric`**, **`org.mockito:mockito-core`** — unit tests.
  - **`dev.detekt`**, **`org.jlleitschuh.gradle.ktlint`**, **`com.github.ben-manes.versions`** — Gradle build plugins.

### Third-Party Rust Crates

Workspace `Cargo.lock` is audited with `deny.toml` (`cargo deny check advisories bans licenses sources`) against RustSec and an explicit SPDX license allowlist (`Apache-2.0`, `BSD-2-Clause`, `BSD-3-Clause`, `IJG`, `ISC`, `MIT`, `MPL-2.0`, `Unicode-3.0`, `Zlib`). Notable shipped crate families by risk, size, or licensing:

- **Hardware FFI / OS / JNI:** `ash` (Vulkan), `glow` (GLES), `libc`, `jni`/`jni-sys`, `glam`, `memmap2` (`pdf_render` and `map_renderer` file mappings).
- **Cryptography & E2EE protocols:** `fips203` (ML-KEM), `fips204` (ML-DSA), `openmls*` (RFC 9420 MLS for RCS), `pgp` (rPGP OpenPGP RFC 9580 for `:securemail`), `keepass` (KDBX4 for `:passwords`), RustCrypto primitives (`aes`, `aes-gcm`, `aes-gcm-siv`, `chacha20poly1305`, `sha2`, `sha3`, `hmac`, `hkdf`, `curve25519-dalek`, `x25519-dalek`, `ed25519-dalek`, `p256`, `subtle`), and vendored Apache-2.0 `third_party/betocore` (Nearby/Quick Share crypto).
- **Content filtering & document/media codecs:** `adblock` (Brave Shields engine in `:web`, MPL-2.0 file-level copyleft), `lopdf`, `hayro`, `hayro-jbig2`, `hayro-jpeg2000`, `ttf-parser`, `fax`, `jpeg-decoder`, `jpeg-encoder`, `png`, `tiff`, `flate2`, `ruzstd`, `quick-xml`.
- **Host-only tooling:** `ureq` is used exclusively in host-side build/harvest scripts.

### Bundled Third-Party Assets

- **On-device ML weights** (`photos`, `camera`, `speech`, `translate`, `openassistant`, `games/chess`): Pinned by upstream revision and SHA-256 via `scripts/ml/fetch_*.py` and `scripts/ml/fetch_and_convert.sh` (provenance in each module's `src/main/assets/**/README.md`). `:speech` bundles **Supertonic 3** under an **OpenRAIL** use-restricted license.
- **Android Auto GAL credential** (`auto/protocol/src/main/assets/gal/`): Embedded Google GAL leaf/key/root for head-unit projection interoperability (`GalCredential.kt`); expires `2026-12-09` and cannot be renewed.

---

## 3. Guardrails for New External Hosts or Dependencies

1. **Maven & catalog scope:** `settings.gradle.kts` enforces `FAIL_ON_PROJECT_REPOS`; third-party Maven repositories must be content-scoped (`includeGroup(...)`), and all Gradle artifacts must be declared in `gradle/libs.versions.toml` under `GOOGLE / ANDROID / JETBRAINS` or `THIRD PARTY`.
2. **Rust crate bar:** Shipped Android Rust dependencies must build as pure Rust, comply with workspace `Cargo.toml` lints (`unsafe_code = "deny"`, `unwrap_used = "deny"`, `expect_used = "deny"`, `panic = "deny"`, `indexing_slicing = "deny"`), pass `cargo deny --config deny.toml check advisories bans licenses sources`, and pass `python3 scripts/verify_seccomp_binaries.py`.
3. **External server bar:** Every networked app must route HTTP/WS traffic through a single public `network.Networking` entry point over `:library:network`'s `NetworkClient` with the narrowest `TrustBundle`, gate optional external services behind explicit user opt-in, and document every external host in Section 1 in the same commit.
