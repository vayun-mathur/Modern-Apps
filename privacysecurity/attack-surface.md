# Attack Surface

Active attack surfaces, landed OS hardening, and open gaps across Modern-Apps (`81` Android app APKs — `80` app modules including `:musichoarder` plus `:watch:wear` — plus `:communicate-dev` for dev builds).

---

## 1. Third-Party Native C/C++ Boundary

Only `:communicate` (and its dev-only companion library `:communicate-dev`) bundles third-party native code (`org.signal:ringrtc-android` in release/dev; `org.signal:libsignal-android` in dev only):

- **RingRTC (`org.signal:ringrtc-android`, `android:process=":webrtc"`):** Exposes native C++/Rust WebRTC media, ICE, DTLS, SRTP, and RTP codec parsers to untrusted remote peer packets. Running in `:webrtc` (`WebRtcProcessService`) isolates call processing from the main UI process and local message database, but the `:webrtc` process still requires `ALLOW_NET` and audio/camera IPC access.
  - *Open gap:* Audit tighter `:webrtc` permission and media-codec constraints, and track upstream Signal security releases closely.
- **libsignal (`org.signal:libsignal-android`, dev-only via `:communicate-dev`):** Crypto and envelope parsing run inside `SignalCryptoIsolatedService` (`android:isolatedProcess="true"`) constrained by `:library:seccomp`'s 36-syscall `IsolatedWorker` profile (Binder-only `ioctl`, `PROT_EXEC` rejected on `mmap`/`mprotect`, filesystem and socket syscalls denied), while `SignalCdsi` (`libsignal.net.Network`) runs in `SignalNetProcessService` (`android:process=":signal_net"`). The exposed boundary is malformed IPC data crossing Binder and protocol/state-machine bugs within Signal message handling.

---

## 2. Rust `unsafe` Surface

Workspace `Cargo.toml` sets `unsafe_code = "deny"` and `unsafe_op_in_unsafe_fn = "deny"` by default. Remaining `unsafe` blocks and `unsafe fn` declarations are concentrated in three categories:

- **Hardware graphics / compute FFI:** Vulkan (`ash`) and GLES/EGL (`glow` / raw GL bindings) across `library/map` (75), `library/ml` (56), `games/voxels` (39), `library/gpu` (20), `library/avatar` (18), `games/kart` (14), and `maps` (3). Risks include driver ABI misuse, lifetime/synchronization errors across GPU command buffers, and malformed geometry or shader inputs reaching vendor GPU drivers.
- **OS and JNI shims:**
  - `#[allow(unsafe_code)]` raw Linux Landlock sandbox (`src/landlock.rs`), seccomp-BPF filter install (`src/install.rs`), and async-signal-safe `SIGSYS` forensic trap recorder (`src/trap.rs`) in `library/seccomp` (21).
  - JNI marshaling / FFI boundaries in `library/e2ee-p2p` (32), `library/jni-bridge` (7), `networklocation` (7), `web` (6), `pdf` (3), `communicate-dev` (3), and `vpn` (1).
- **SIMD cryptography:** Constant-time and SIMD intrinsics/assembly inside RustCrypto and `curve25519-dalek`.

---

## 3. Kernel, OS, and Native Binary Hardening

- **Linux Landlock filesystem sandbox (`:library:seccomp`, `src/landlock.rs`):**
  - `SeccompInitProvider` (`android:initOrder="1000"`) enforces a pure-Rust, zero-dependency Linux Landlock ruleset via raw syscalls (`landlock_create_ruleset` 444, `landlock_add_rule` 445, `landlock_restrict_self` 446) strictly **before** installing the seccomp-BPF filter (so `landlock_*` syscalls remain blocked with `ENOSYS` afterward).
  - Probes the kernel ABI (`v1`..`v5`) and degrades cleanly to `LandlockStatus::Unsupported` on kernels without Landlock (`ENOSYS`/`EOPNOTSUPP`). Clamps `handled_access_fs` to the host ABI and inode type, granting read-only + execute on Android system/runtime trees, R/W + `IOCTL_DEV` on `/dev`, R/W on app-private `Context` directories (plus `/data/local/tmp` only when `FLAG_DEBUGGABLE`), and conditional shared storage (`/storage`, `/sdcard`, `/mnt`) only when `SeccompPolicy.allowsSharedStorage(flags)` is true.
- **Seccomp-BPF explicit syscall allowlist (`:library:seccomp` `App` & `IsolatedWorker` profiles):**
  - The `aarch64` `App` profile is an explicit app-wide allowlist permitting 157 syscalls for offline apps (163 when `ALLOW_NET` or `ALLOW_BLUETOOTH` enables the 6 `APP_NET_SOCKETS` syscalls: `bind`, `listen`, `accept`, `accept4`, `recvmmsg`, `sendmmsg`); zero unlisted syscalls execute a Linux kernel syscall handler. Exploit-only, privilege-escalation, and container-escape syscalls in `APP_HARD_DENY` (53 syscalls including `bpf`, `perf_event_open`, `ptrace`, `process_vm_writev`, `unshare`, `setns`, `pivot_root`, `chroot`, `mount`, `umount2`, `open_tree`, `move_mount`, `fsopen`, `fsconfig`, `fsmount`, `fspick`, `mount_setattr`, `swapon`, `swapoff`, `init_module`, `finit_module`, `delete_module`, `kexec_load`, `kexec_file_load`, `reboot`, `execveat`, `keyctl`, `add_key`, `request_key`, `io_uring_*`, `set*uid*`/`set*gid*`/`setgroups`, `settimeofday`, `clock_settime`, `adjtimex`, `clock_adjtime`, `sethostname`, `setdomainname`, `acct`, `syslog`, `quotactl`, `quotactl_fd`, `mknodat`, `personality`), `clone(CLONE_NEW*)`, `x86_64` x32 ABI syscalls, architecture mismatches, and all `IsolatedWorker` violations hard-deny with `SIGSYS`/`KILL_PROCESS`. Every other unlisted `App` syscall (including OEM vendor probes, AOSP fallback probes such as `landlock_*`, and future Linux 6.15+/Android 18+ syscalls) returns `SECCOMP_RET_ERRNO(ENOSYS)` without executing any kernel handler, while disallowed `socket()`/`socketpair()` families return `SECCOMP_RET_ERRNO(EAFNOSUPPORT)`, offline `APP_NET_SOCKETS` and addressed `sendto`/`recvfrom` return `SECCOMP_RET_ERRNO(EACCES)`, and unlisted `prctl()` options return `SECCOMP_RET_ERRNO(EINVAL)`. Verified by static ELF scanning (`scripts/verify_seccomp_binaries.py`), exhaustive cBPF VM simulation (`tests/bpf_exhaustive.rs`), Linux kernel tests (`tests/kernel_*.rs`), and live Android emulator sweeps across API 31, 33, 34, 35, and 36.
  - Permitted `ioctl()` targets include vendor GPU/DRM drivers (Mali, Adreno, PowerVR), Binder, dma-buf, ashmem, sync, `UFFDIO`, fs-verity, F2FS atomic-write, and benign TTY ioctls; app-wide capability flags additionally enable `TUN*` (`ALLOW_VPN`), `USBDEVFS` (`ALLOW_USB`), and V4L2 `VIDIOC_*` (`ALLOW_CAMERA`). Denied `App` `ioctl()` commands (including `TIOCSTI`/`TIOCLINUX`, `KVM`/`VHOST`, raw block/SCSI/loop/device-mapper, filesystem/ext4/f2fs/fscrypt admin ioctls, and ungated `TUN`/`USBDEVFS`/`VIDIOC` ranges) return `SECCOMP_RET_ERRNO(ENOTTY)` before reaching any kernel handler, while `IsolatedWorker` hard-denies all non-Binder `ioctl()` calls. Vendor GPU/DRM `ioctl` handlers remain a major Android kernel-exploit surface.
  - `execve` is permitted in `APP_UNCONDITIONAL` because Android's `debuggerd` / `crash_dump64` invokes it during crash handling.
  - *Open gap:* Track Android `crash_dump` mechanics for reducing `execve` exposure.
- **Fleet-wide Android manifest & ELF binary hardening (`HardeningManifest.kt`, `NetworkSecurityConfigGen.kt`, `.cargo/config.toml`):**
  - `GenerateHardeningManifestTask` (`build-logic/src/main/kotlin/HardeningManifest.kt`) injects `android:memtagMode="sync"` (synchronous ARM MTE tag checking), `android:nativeHeapZeroInitialized="true"` (API 31+), `android:allowCrossUidActivitySwitchFromBelow="false"` (API 34+ anti-task-hijacking), and `android:networkSecurityConfig="@xml/network_security_config"` (OS-level CA pinning and fail-closed `<base-config><trust-anchors /></base-config>` from `NetworkSecurityConfigGen.kt`, retiring code-level `TrustBundle`) into every app's merged manifest. `packaging.jniLibs.useLegacyPackaging = false` ensures `android:extractNativeLibs="false"` and direct mmap of `.so`/`.dex`.
  - `.cargo/config.toml` compiles all Android Rust `.so` targets (`aarch64-linux-android`, `armv7-linux-androideabi`, `x86_64-linux-android`) with Full RELRO (`-C relro-level=full`, `-Wl,-z,relro`, `-Wl,-z,now`), non-executable stack (`-Wl,-z,noexecstack`), and 16 KiB ELF segment alignment (`-Wl,-z,max-page-size=16384`).
  - *Open gap:* ARM64 BTI / PAC-RET (`-Z branch-protection=bti,pac-ret`) remains nightly-only on stable `rustc` 1.97.0 and is deferred until stabilized on a `-C` flag.
- **Platform native components:** Apps depend on Android's system Chromium `WebView` (isolated renderer process), OS `androidx.sqlite:sqlite-framework` (`libsqlite.so`), and Android `MediaCodec` / Widevine CDM pipelines (media/DRM decoding in `:youpipe`, `:uniflix`, `:podcasts`, `:photos`, `:camera`, `:music`), inheriting the device's OS security patch level for vulnerabilities in those components.

---

## 4. Memory-Safe Protocol, Parser, and WebView Logic Surfaces

In-tree Kotlin and Rust engines remain exposed to protocol state-machine bugs, request smuggling, SSRF, algorithmic DoS, decompression bombs, and WebView bridge flaws:

- **HTTP/2 & HPACK (`:library:network`):** `PooledHttpEngine` (RFC 9113 HTTP/2 multiplexing and trailers, RFC 7541 HPACK header/Huffman decoding, TLS ALPN pooling, `RedirectCredentialPolicy`).
- **TLS 1.3 (`:watch` `watch_tls`):** Sans-I/O RFC 8446 TLS 1.3 client (`HelloRetryRequest`, mutual client certs, RFC 5705/8446 `export_keying_material`) handling local LAN wireless ADB pairing traffic.
- **JS plugin sandbox (`:uniflix` `uniflix_js` + `JsPluginEngine`):** Executes untrusted user-installed JS plugins/addons under wall-clock, call-stack, and 128 MiB heap caps with SSRF/private-IP and redirect-downgrade checks; exposed to interpreter DoS, sandbox logic flaws, and SSRF bypasses.
- **Git & Smart HTTP v1 (`:code` `code_git`):** Parses untrusted remote Git packfiles, objects, refs, and Smart HTTP v1 responses routed via `library/jni-http` and `NativeHttpBridge`.
- **Stripe REST checkout (`:globalesim`, `:travel`):** Handles live card PAN/CVC and `client_secret` in transient memory against `api.stripe.com` (`POST /v1/payment_methods`, `POST /v1/payment_intents/{id}/confirm`); exposed to accidental logging, `SavedState` persistence, or response-parsing bugs. (`:fooddelivery` no longer handles cards in-app; hosted checkout opens externally in the browser via `continueUrl`.)
- **Document, image, and filter parsers:** `lopdf`, `hayro*`, `ttf-parser`, image decoders (`:pdf`, `:books`, `:photos`), and `adblock` (`:web`) parse untrusted files and web inputs.
- **WebView surfaces:**
  - `:web`: full browser running untrusted web content and service workers (`adblock` filtering, per-origin consent prompts for WebUSB, WebSerial, WebHID, Web Bluetooth, Web NFC, and Web MIDI, plus LAN access prompts).
  - `:shop`: UCP Embedded Checkout loading external merchant `continue_url` (and `shop.app`) with an origin-scoped `WebViewCompat.addWebMessageListener` bridge.
  - `:library:ui`: conditional 3DS redirect WebView loading bank ACS URLs when Stripe returns `next_action.redirect_to_url`.
  - `:taxi`: HTTPS-only `UberWebView` (`*.uber.com` navigation allowlist, `m.uber.com`-scoped capture hook) for Uber sign-in/booking.
  - `:uniflix`: `ArkoseChallengeDialog` loading provider challenge hosts.
  - `:youpipe`: headless `SharedWebViewRuntime` for SABR BotGuard PoToken generation.
  - `:code`: HTML/JS preview WebView with JavaScript enabled for HTML/JS files.
- *Open gap:* Expand property and corpus fuzzing across HPACK, HTTP/2 frames, `watch_tls` handshake parsing, `uniflix_js` parsing/evaluation, and `code_git` packfile parsing, alongside adversarial review on WebView bridge changes.

---

## 5. Data-at-Rest and Window-Privacy Hardening

- **OS tapjacking (`HIDE_OVERLAY_WINDOWS`) & Recents privacy (`setRecentsScreenshotEnabled`):** `MaActivity` / `MaFragmentActivity` and `HideOverlayWindowsEffect` (`:library:ui`) provide opt-in OS tapjacking protection (`Window.setHideOverlayWindows(true)` on API 31+, backed by `android.permission.HIDE_OVERLAY_WINDOWS`) and Recents snapshot suppression (`Activity.setRecentsScreenshotEnabled(false)` on API 33+, without setting `FLAG_SECURE` so normal screenshots keep working). Active on sensitive apps: `hideOverlayWindows = true` on `:appstore`, `:globalesim`, `:openassistant`, `:passwords`, `:securemail`, `:travel`, and `:wallet`; `hideRecentsScreenshot = true` on `:email`, `:globalesim`, `:health`, `:passwords`, `:securemail`, `:travel`, and `:wallet`; `FLAG_SECURE` on `:passwords` and `:parentalcontrols`.
- **Android FBE (`fscrypt`) AFU, root, and TEE boundaries:** Room databases (`:library:room` on OS `androidx.sqlite:sqlite-framework`) and app Credential-Encrypted (CE) directories rely on Android File-Based Encryption (`fscrypt`) tied to the lockscreen credential. In After-First-Unlock (AFU) state, a rooted device, kernel compromise, or weak/budget TEE can read CE files directly; `:passwords` (`VaultCrypto` + `VaultSession` backed by per-use biometric-bound Keystore keys and a non-secret autofill metadata index) and `:photos` `VaultRepository` (Photos Secure Folder) add an extra user-gated encryption layer for their vault secrets.
