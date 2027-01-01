# Supply Chain Risks

External third-party servers, third-party libraries, and bundled third-party assets across Modern Apps (81 Android app APKs — 80 app modules including `:musichoarder`, plus `:watch:wear` — and `:communicate-dev` for dev builds).

---

## 1. External Third-Party Servers

Android enforces each app's allowed domains and trusted Certificate Authorities at the OS level via build-generated network security configs (`build-logic/src/main/kotlin/NetworkSecurityConfigGen.kt`, root certificates in `build-logic/ca/`). Apps locked solely to our own first-party servers — including `:calculator` (locked strictly to `static.maproj.org`), `appstore`, `education`, `everysync`, `findfamily`, `fooddelivery`, `games/voxels`, `networklocation`, `office`, `openassistant`, `passwords`, `photos`, `recipes`, `securemail`, `translate`, `updater`, `wallet`, `watch`, and `weather` — are documented in `privacysecurity/apis.md`.

### Always-Used Third-Party Servers

| App | Domain & CA Restriction | Third-Party Hosts | Purpose |
| :--- | :--- | :--- | :--- |
| **`taxi`** | Map tiles (`data.maproj.org`) pinned to our 6 roots; Stripe (`api.stripe.com`) pinned to DigiCert G2; Uber/Lyft web hosts use a trimmed 15-CA list (`taxi/build.gradle.kts`). | `api.lyft.com`, `lyft.com`, `cn-geo1.uber.com`, `m.uber.com` (`*.uber.com` WebView auth/CDN), `api.stripe.com`, `payments.braintree-api.com` | Ride quotes, booking, Uber sign-in, and Lyft card tokenization. |
| **`youpipe`** | Locked to `static.maproj.org` (DeArrow branding mirror) and the listed YouTube/Google domains, trusting only our 6 Let's Encrypt & Google Trust Services roots (`youpipe/build.gradle.kts`). | `*.youtube.com`, `youtu.be`, `*.googlevideo.com`, `youtubei.googleapis.com`, `*.ytimg.com`, `*.ggpht.com`, `*.googleusercontent.com`, `*.gstatic.com`, `suggestqueries.google.com`, `www.google.com`, `jnn-pa.googleapis.com` | Video metadata, streams, captions, search suggestions, player script fetches, and BotGuard attestation. |
| **`musichoarder`** | Locked to the listed YouTube Music/Google domains, trusting only our 6 Let's Encrypt & Google Trust Services roots (`musichoarder/build.gradle.kts`). | `music.youtube.com`, `www.youtube.com`, `youtube.com`, `m.youtube.com`, `youtu.be`, `youtubei.googleapis.com`, `*.googlevideo.com`, `*.googleusercontent.com`, `*.ytimg.com`, `*.ggpht.com` | YouTube Music search, browse, lyrics, audio streams, downloads, and cover art. |

### Optional & User-Configured Third-Party Servers

| App | Domain & CA Restriction | When Used | Third-Party Hosts |
| :--- | :--- | :--- | :--- |
| **`maps`** | Locked to our servers and the listed Google domains, trusting only our 6 Let's Encrypt & Google Trust Services roots (`maps/build.gradle.kts`). | Turning on the opt-in Google Services toggle | `www.google.com`, `maps.googleapis.com`, `streetviewpixels-pa.googleapis.com`, `*.googleusercontent.com` (place details, reviews, photos, Street View). |
| **`communicate` / `communicate-dev`** | Any host using Android system CAs (`communicate/build.gradle.kts`). | Signing into a messaging or calling line (Google Voice in release; Signal, WhatsApp, and carrier RCS in `:communicate-dev`) | **Google Voice:** `clients6.google.com`, `voice.google.com`, `wss://web.voice.telephony.goog/websocket`<br>**Signal (`:communicate-dev`):** `chat.signal.org`, `wss://grpc.chat.signal.org`, `cdsi.signal.org`, `cdn*.signal.org`, `storage.signal.org`, `sfu.voip.signal.org`, `signalcaptchas.org`<br>**WhatsApp (`:communicate-dev`):** `g.whatsapp.net`, `v.whatsapp.net`, `graph.whatsapp.com`, `mmg.whatsapp.net`, `mmg-fallback.whatsapp.net`, `web.whatsapp.com`<br>**RCS (`:communicate-dev`):** Carrier IMS/MSRP endpoints. |
| **`email`** | Any host using Android system CAs (`email/build.gradle.kts`). | Adding an IMAP/SMTP account | Preset providers (Gmail, Outlook/Office 365 + Microsoft OAuth `login.microsoftonline.com` / `outlook.office.com`, Yahoo, AOL, iCloud, Fastmail) or any user-entered mail server. |
| **`games/chess`** | Locked to `lichess.org`, trusting only our 6 Let's Encrypt & Google Trust Services roots (`games/chess/build.gradle.kts`). | Signing into Lichess | `lichess.org` (OAuth and Board API). |
| **`web`** | Any host using Android system and user CAs; public cleartext HTTP blocked by `web/src/main/java/com/vayunmathur/web/domain/LanPolicy.kt` (`web/src/main/res/xml/network_security_config.xml`). | Browsing or searching | Visited websites and selected search engine (`duckduckgo.com`, `google.com`, `bing.com`, `search.brave.com`, `startpage.com`, `ecosia.org`, `qwant.com`, or first-party Modern Apps Search). |
| **`travel`** | Locked to `api.maproj.org` (our 6 roots) and `api.stripe.com` (DigiCert G2) (`travel/build.gradle.kts`). | Paying by card in the checkout sheet | `api.stripe.com` (plus bank 3DS challenge URL in a temporary WebView when requested by the card issuer). |
| **`globalesim`** | Locked to `api.maproj.org` and `static.maproj.org` (rates mirror, our 6 roots) and `api.stripe.com` (DigiCert G2) (`globalesim/build.gradle.kts`). | Topping up eSIM credit by card | `api.stripe.com` (plus bank 3DS challenge URL when requested; crypto top-ups open a hosted checkout link in the browser). |
| **`shop`** | `api.maproj.org` pinned to our 6 roots; merchant checkout uses Android system CAs (`shop/build.gradle.kts`). | Starting merchant checkout | Merchant checkout URL (and `shop.app` where used) in the embedded checkout WebView. |
| **`uniflix`** | `api.maproj.org` and `static.maproj.org` pinned to our 6 roots; plugins use Android system CAs (`uniflix/build.gradle.kts`). | Running user-installed addons/plugins or provider sign-in checks | User-installed plugin/addon hosts and provider Arkose challenge hosts. |
| **`podcasts`** | `api.maproj.org` and `static.maproj.org` pinned to our 6 roots; media/RSS hosts use Android system CAs (`podcasts/build.gradle.kts`). | Playing/downloading episodes, loading external chapters/artwork, or adding private RSS feeds | Publisher audio, chapter JSON, artwork, and private RSS/Atom hosts. |
| **`news`** | `static.maproj.org` pinned to our 6 roots; article hosts use Android system CAs (`news/build.gradle.kts`). | Opening a full article | Publisher article website. |
| **`code`** | Any host using Android system CAs (`code/build.gradle.kts`). | Cloning, fetching, pulling, or pushing a Git repo | User-configured Git remote hosts. |
| **`backup`** | Any host using Android system CAs (`backup/build.gradle.kts`). | Running a remote WebDAV backup | User-configured WebDAV server. |
| **`euicc`** | Any host using Android system CAs plus GSMA RSP2 Root CI1 (`euicc/build.gradle.kts`). | Installing an eSIM activation code | Carrier SM-DP+ server specified in the activation code. |
| **`vpn`** | Public HTTPS blocked by Android (`vpn/build.gradle.kts`). | Activating a WireGuard tunnel | Raw UDP packets to user-imported WireGuard peer endpoints. |

---

## 2. Third-Party Software & Bundled Assets

### Third-Party Android Libraries

Every shipped APK (release and dev) contains only Google (`com.android.*`, `androidx.*`, `com.google.*`) and JetBrains (`org.jetbrains.kotlin*`) Android libraries, with zero third-party native C/C++ libraries. `:library:ink` is pure Kotlin, and `:library:xr` excludes Google Play Services and ARCore (`com.google.ar:core`, `arcore-play-services`, `com.google.android.gms`), while phone, watch, and TV builds use `:library:xr-stub`. All calling and Signal/MLS cryptography run in workspace-compiled pure Rust (`communicate_rtc`, `communicate_signal`, `communicate_signal_pq`, `communicate_mls`).

- **Host-only test and build tools** (`gradle/libs.versions.toml`): `robolectric` (`4.18.1`), `mockito-core` (`5.25.0`), `detekt` (`2.0.0-alpha.6`), `ktlint` (`14.2.0`), `com.github.ben-manes.versions` (`0.66.0`).

### Third-Party Rust Crates

Audited with `cargo deny` (`deny.toml`, `Cargo.lock`) against RustSec advisories, crates.io-only sources, explicit bans on C TLS/crypto libraries (`openssl`, `openssl-sys`, `native-tls`, `boring`, `boring-sys`, `aws-lc-sys`), and an explicit SPDX license allowlist:

- **Graphics & OS bindings:** `ash` (Vulkan), `glow` (GLES), `libc`, `jni`/`jni-sys`, `glam`.
- **WebRTC, cryptography & E2EE:** `str0m` and `dimpl` (pure-Rust WebRTC, DTLS 1.2, TURN, Signal 1:1 V4, and Signal Group SFU in `:communicate`), `fips203` (ML-KEM), `fips204` (ML-DSA), `libcrux-ml-kem`, `openmls*` (MLS for RCS in `:communicate-dev`), `pgp` (OpenPGP in `:library:e2ee-openpgp`), `keepass` (KDBX4 in `:passwords`), `snow`, `argon2`, `x509-cert`, RustCrypto primitives (`aes`, `aes-gcm`, `aes-gcm-siv`, `chacha20poly1305`, `sha1`, `sha2`, `sha3`, `hmac`, `hkdf`, `curve25519-dalek`, `x25519-dalek`, `ed25519-dalek`, `p256`, `subtle`), vendored `third_party/betocore` (Nearby Share crypto), and vendored `third_party/libsignal` + `third_party/spqr` (pure-Rust Signal protocol, post-quantum ratchet, GroupsV2 zkgroup, and `attest` SGX DCAP attestation in `:communicate-dev`).
- **Filtering, documents & media:** `adblock` (Brave Shields engine in `:web`), `lopdf`, `hayro`, `hayro-jbig2`, `hayro-jpeg2000`, `ttf-parser`, `fax`, `jpeg-decoder`, `jpeg-encoder`, `png`, `tiff`, `flate2` (`miniz_oxide`), `ruzstd`, `zstd`, `quick-xml`.
- **Host-only build scripts:** `ureq`, `mimalloc`.

### Bundled Third-Party Assets

- **On-device ML weights** (`photos`, `camera`, `library/ocr`, `rewind`, `speech`, `translate`, `openassistant`, `games/chess`, `youpipe`): Pinned by upstream revision and SHA-256 (`scripts/ml/fetch_*.py`, provenance in each module's `src/main/assets/**/README.md`). `:speech` bundles Supertonic 3 under an OpenRAIL license.
- **Android Auto head-unit credential** (`auto/protocol/src/main/assets/gal/`, `auto/protocol/src/main/java/com/vayunmathur/auto/protocol/GalCredential.kt`): Google GAL certificate/key for head-unit projection interoperability; expires `2027-03-31`.

---

## 3. Guardrails for Dependencies & External Hosts

- **Gradle dependencies:** `settings.gradle.kts` locks repositories strictly to Google Maven and Maven Central, and all artifacts are declared in `gradle/libs.versions.toml`.
- **Rust crates:** Workspace `Cargo.toml` denies `unsafe`, panics, unwraps, and unchecked indexing by default; CI checks `deny.toml` and `scripts/verify_seccomp_binaries.py`.
- **App networking:** Every networked app routes HTTP and WebSocket traffic through one `network.Networking` entry point over `:library:network`'s `NetworkClient` (`library/network/`), uses the narrowest per-app domain and CA policy (`build-logic/src/main/kotlin/NetworkSecurityConfigGen.kt`), gates optional third-party services behind user opt-in, and lists every external host in Section 1.
