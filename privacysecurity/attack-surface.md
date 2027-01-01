# Attack Surface

Active attack surfaces, OS and binary protections, and open gaps across Modern Apps (81 Android app APKs — 80 app modules including `:musichoarder`, plus `:watch:wear` — and `:communicate-dev` for dev builds).

---

## 1. Native Code & Process Isolation

Every release and dev APK ships zero third-party native C/C++ libraries. All custom native code is pure Rust compiled from this workspace:

- **Calling & WebRTC (`:communicate`):** Google Voice, WhatsApp 1:1, Signal 1:1, and Signal Group SFU calling run in pure Rust (`communicate_rtc` in `communicate/src/main/rust/` using `str0m` and `dimpl`, plus RFC 5766/8656 TURN, OS-TLS `TurnTlsProxy`, X25519 DHE-SRTP, per-frame AES-256-GCM E2EE, and MRP). Media capture, hardware `MediaCodec` encoding/decoding, and untrusted packet parsing execute inside an isolated `:webrtc` process (`communicate/src/main/java/com/vayunmathur/communicate/service/WebRtcProcessService.kt`) with network, audio, and camera IPC access.
- **Signal protocol & contact discovery (`:communicate-dev`):** Signal messaging, GroupsV2 zkgroup, and sans-I/O CDSI SGX DCAP attestation run in-process in pure Rust (`communicate_signal_pq` in `communicate-dev/src/main/rust-signal/` over vendored `third_party/libsignal/`, `third_party/spqr/`, and `attest`), with WebSocket and HTTPS transport handled by `:library:network` under Android OS TLS.
- **Handwriting & spatial UI:** `:library:ink` is pure Kotlin, and `:library:xr` compiles only Jetpack XR libraries (excluding Google Play Services and ARCore native libraries), while phone, watch, and TV builds substitute `:library:xr-stub`.

---

## 2. Rust `unsafe` Code

Workspace `Cargo.toml` denies `unsafe` by default. Remaining `unsafe` blocks and functions live in three areas:

- **GPU & compute drivers:** Vulkan (`ash`) and OpenGL ES (`glow`) bindings in `library/ml` (91), `library/map` (75), `games/voxels` (40), `library/gpu` (21), `library/avatar` (19), `games/kart` (15), and `maps` (6). Risks: driver ABI misuse, GPU synchronization/lifetime bugs, and malformed geometry or shaders reaching vendor GPU drivers.
- **OS sandbox & JNI bridges:** Landlock/seccomp installation and crash-trap handling in `library/seccomp` (22), plus JNI bridges in `library/e2ee-p2p` (32), `networklocation` (9), `library/jni-bridge` (7), `web` (6), `pdf` (4), `communicate-dev` (3), and `vpn` (1).
- **Cryptography:** Constant-time and SIMD routines inside RustCrypto and `curve25519-dalek`.

---

## 3. OS, Kernel & Binary Protections

- **Filesystem confinement (Landlock):** Every app restricts its own filesystem access at startup on supported kernels to read-only Android system trees, `/dev`, its own private app data directory, and shared storage only for apps that need it (`library/seccomp/src/main/rust/src/landlock.rs`, `library/seccomp/src/main/java/com/vayunmathur/library/seccomp/SeccompInitProvider.kt`).
- **System-call allowlist (seccomp):** Every app runs under an explicit app-wide syscall allowlist — 157 syscalls on 64-bit ARM for offline apps, plus 6 socket syscalls for apps with network or Bluetooth access (`library/seccomp/src/main/rust/src/policy.rs`, `syscalls_aarch64.rs`, `ioctl.rs`). Privilege-escalation and container-escape syscalls terminate the process immediately; unlisted syscalls, disallowed socket families, and disallowed device `ioctl` commands are rejected before reaching the kernel. Vendor GPU/DRM `ioctl` handlers remain a major Android kernel attack surface, and `execve` stays permitted app-wide for Android's crash dumper (`debuggerd`).
  - *Open gap:* Track Android crash-dump mechanics for reducing `execve` exposure.
- **App manifest & TLS hardening:** Build conventions apply synchronous ARM Memory Tagging (MTE), zero-initialized native heap, anti-task-hijacking, direct uncompressed native-library loading, and per-app OS domain/CA pinning to every APK (`build-logic/src/main/kotlin/HardeningManifest.kt`, `build-logic/src/main/kotlin/NetworkSecurityConfigGen.kt`).
- **Native Rust binary hardening:** All Android `.so` libraries compile with Full RELRO, a non-executable stack, and 16 KiB page alignment (`.cargo/config.toml`).
  - *Open gap:* Enable ARM64 BTI and PAC-RET once stabilized in `rustc`.
- **Android platform components:** Apps rely on system Chromium WebView, OS SQLite, and Android MediaCodec / Widevine CDM, inheriting the device's OS security patch level.

---

## 4. Parsers, Protocols & WebViews

Memory-safe Kotlin and Rust engines exposed to untrusted input (state-machine bugs, SSRF, decompression/CPU DoS, and WebView bridge flaws):

- **Networking, WebRTC & TLS:** HTTP/2 and HPACK client (`library/network/`), pure-Rust WebRTC/TURN/SFU engine (`communicate/src/main/rust/`), sans-I/O TLS 1.3 client for watch pairing (`watch/`), and Smart HTTP Git client + packfile parser (`code/`).
- **JavaScript plugin sandbox:** Pure-Rust JS engine running user-installed addons in `:uniflix` under wall-clock, stack, and 128 MiB memory caps with private-IP SSRF checks (`library/js-engine/`, `uniflix/src/main/java/com/vayunmathur/uniflix/data/JsPluginEngine.kt`).
- **Card payment sheets:** Native Stripe card entry in `:globalesim` and `:travel` handles live card details in transient memory (`library/ui/`, `library/network/`).
- **Document, image & adblock parsers:** PDF, font, image, and archive decoders (`pdf/`, `books/`, `photos/`) and the `adblock` filter engine (`web/`).
- **WebView surfaces:**
  - `:web` — full browser with per-origin prompts for hardware APIs and LAN access.
  - `:shop` — merchant checkout WebView with an origin-scoped message bridge.
  - `:library:ui` — conditional 3DS bank challenge WebView during Stripe card payment.
  - `:taxi` — Uber sign-in WebView restricted to `*.uber.com`.
  - `:uniflix` — provider Arkose challenge WebView.
  - `:youpipe` — headless WebView for SABR PoToken generation.
  - `:code` — local HTML/JS file preview WebView.
- *Open gap:* Expand fuzzing across HTTP/2/HPACK, `communicate_rtc`, `watch` TLS 1.3, `uniflix` JS engine, and `code` Git packfiles, alongside adversarial review of WebView bridges.

---

## 5. On-Device Data & Window Privacy

- **Tapjacking, Recents & screenshot protection** (`library/ui/src/main/java/com/vayunmathur/library/ui/MaActivity.kt`, `HideOverlayWindowsEffect.kt`):
  - **Overlay blocking (anti-tapjacking):** Active on `appstore`, `globalesim`, `openassistant`, `passwords`, `securemail`, `travel`, and `wallet`.
  - **Hidden from Recents switcher:** Active on `email`, `globalesim`, `health`, `passwords`, `securemail`, `travel`, and `wallet`.
  - **Screenshots & screen recording blocked:** Active on `passwords` and `parentalcontrols` (during PIN entry/setup).
- **Data at rest:** App databases and private files are protected by Android File-Based Encryption (tied to the lockscreen credential) and SELinux app isolation against other apps and offline extraction while locked. Once the device is unlocked, a rooted OS or compromised kernel can read any unlocked app's data regardless. Separately encrypted vaults such as `:passwords` (`passwords/src/main/java/com/vayunmathur/passwords/data/VaultCrypto.kt`) add a user-gated layer so the app itself cannot read those secrets until the user actively unlocks the vault.
