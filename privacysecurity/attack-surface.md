# Attack Surface

Active attack surfaces and open hardening gaps across Modern-Apps (`80` Android app APKs plus `:communicate-dev`).

---

## 1. Third-Party Native C/C++ Boundary

Only `:communicate` and `:communicate-dev` bundle third-party native code (`org.signal:ringrtc-android` and `org.signal:libsignal-android`):

- **RingRTC (`org.signal:ringrtc-android`, `android:process=":webrtc"`):** Exposes native C++/Rust WebRTC media, ICE, DTLS, SRTP, and RTP codec parsers to untrusted remote peer packets. Running in `:webrtc` isolates call processing from the main UI process and local message database, but the `:webrtc` process still requires `ALLOW_NET` and audio/camera IPC access.
  - *Open gap:* Audit tighter `:webrtc` permission, syscall, and media-codec constraints, and track upstream Signal security releases closely.
- **libsignal (`org.signal:libsignal-android`, `android:isolatedProcess="true"`):** Runs Signal cryptographic/envelope parsing and CDSI enclave verification inside an isolated service constrained by `:library:seccomp`'s 36-syscall `IsolatedWorker` profile (Binder-only `ioctl`, `PROT_EXEC` rejected on `mmap`/`mprotect`, filesystem and socket syscalls denied). The exposed boundary is malformed IPC data crossing Binder and protocol/state-machine bugs within Signal message handling.

---

## 2. Rust `unsafe` Surface

Workspace `Cargo.toml` sets `unsafe_code = "deny"` and `unsafe_op_in_unsafe_fn = "deny"` by default. Remaining `unsafe` blocks are concentrated in three categories:

- **Hardware graphics / compute FFI:** Vulkan (`ash`) and GLES/EGL (`glow` / raw GL bindings) across `library/map` (75), `library/ml` (57), `games/voxels` (40), `library/gpu` (21), `library/avatar` (19), `games/kart` (15), and `maps` (5). Risks include driver ABI misuse, lifetime/synchronization errors across GPU command buffers, and malformed geometry or shader inputs reaching vendor GPU drivers.
- **OS and JNI shims:**
  - `#[allow(unsafe_code)]` kernel filter install and async-signal-safe `SIGSYS` handler in `library/seccomp` (`src/install.rs`, `src/trap.rs`).
  - JNI marshaling boundaries in `library/jni-bridge`, `library/e2ee-p2p`, and `networklocation` (9).
- **SIMD cryptography:** Constant-time and SIMD intrinsics/assembly inside RustCrypto and `curve25519-dalek`.

---

## 3. Kernel and OS Attack Surface

- **Open `ioctl()` drivers and `execve` in UI apps (`:library:seccomp` `App` profile):**
  - The `aarch64` `App` profile is a strict explicit allowlist permitting 157 syscalls for offline apps (163 when `ALLOW_NET` or `ALLOW_BLUETOOTH` enables the 6 `APP_NET_SOCKETS` syscalls: `bind`, `listen`, `accept`, `accept4`, `recvmmsg`, `sendmmsg`); zero unlisted syscalls execute a Linux kernel syscall handler. Exploit-only, privilege-escalation, and container-escape syscalls in `APP_HARD_DENY` (`bpf`, `perf_event_open`, `ptrace`, `process_vm_writev`, `unshare`, `setns`, `pivot_root`, `chroot`, `mount`, `umount2`, `open_tree`, `move_mount`, `fsopen`, `fsconfig`, `fsmount`, `fspick`, `mount_setattr`, `swapon`, `swapoff`, `init_module`, `finit_module`, `delete_module`, `kexec_load`, `kexec_file_load`, `reboot`, `execveat`, `keyctl`, `add_key`, `request_key`, `io_uring_*`, `set*uid*`/`set*gid*`/`setgroups`, `settimeofday`, `clock_settime`, `adjtimex`, `clock_adjtime`, `sethostname`, `setdomainname`, `acct`, `syslog`, `quotactl`, `quotactl_fd`, `mknodat`, `personality`), `clone(CLONE_NEW*)`, `x86_64` x32 ABI syscalls, architecture mismatches, and all `IsolatedWorker` violations hard-deny with `SIGSYS`/`KILL_PROCESS`. Every other unlisted `App` syscall (including OEM vendor probes such as `kcmp`/`rseq`/`pkey_*`/`map_shadow_stack`/`futex_*`, AOSP fallback probes such as `clone3`/`mlock*`/`pidfd_*`/`landlock_*`/`*xattr*`, and future Linux 6.15+/Android 18+ syscalls) returns `SECCOMP_RET_ERRNO(ENOSYS)` without executing any kernel handler, while disallowed `socket()`/`socketpair()` families return `SECCOMP_RET_ERRNO(EAFNOSUPPORT)`, offline `APP_NET_SOCKETS` and addressed `sendto`/`recvfrom` return `SECCOMP_RET_ERRNO(EACCES)`, and unlisted `prctl()` options return `SECCOMP_RET_ERRNO(EINVAL)`. It is verified by static ELF scanning (`scripts/verify_seccomp_binaries.py`), exhaustive cBPF VM simulation (`tests/bpf_exhaustive.rs`), Linux kernel tests (`tests/kernel_*.rs`), and live Android emulator sweeps across API 31, 33, 34, 35, and 36.
  - Permitted `ioctl()` targets include vendor GPU/DRM drivers (Mali, Adreno, PowerVR), Binder, dma-buf, ashmem, sync, `UFFDIO`, fs-verity, F2FS atomic-write, and benign TTY ioctls; capability flags additionally enable `TUN*` (`ALLOW_VPN`), `USBDEVFS` (`ALLOW_USB`), and V4L2 `VIDIOC_*` (`ALLOW_CAMERA`). Denied `App` `ioctl()` commands (including `TIOCSTI`/`TIOCLINUX`, `KVM`/`VHOST`, raw block/SCSI/loop/device-mapper, filesystem/ext4/f2fs/fscrypt admin ioctls, and ungated `TUN`/`USBDEVFS`/`VIDIOC` ranges) are blocked in seccomp with `SECCOMP_RET_ERRNO(ENOTTY)` before reaching any kernel handler, while `IsolatedWorker` hard-denies all non-Binder `ioctl()` calls with `SECCOMP_RET_TRAP`/`SECCOMP_RET_KILL_PROCESS`. Vendor GPU/DRM `ioctl` handlers are a major Android kernel-exploit surface.
  - `execve` is permitted in `APP_UNCONDITIONAL` because Android's `debuggerd` / `crash_dump64` invokes it during crash handling.
  - *Open gap:* Evaluate narrower non-GPU seccomp profiles for background services and track Android `crash_dump` mechanics for reducing `execve` exposure.
- **Platform native components:** Apps depend on Android's system Chromium `WebView` (isolated renderer process), OS `androidx.sqlite:sqlite-framework` (`libsqlite.so`), and Android `MediaCodec` / Widevine CDM pipelines (media/DRM decoding in `:youpipe`, `:uniflix`, `:podcasts`, `:photos`, `:camera`, `:music`), inheriting the device's OS security patch level for vulnerabilities in those components.

---

## 4. Memory-Safe Protocol, Parser, and WebView Logic Surfaces

In-tree Kotlin and Rust engines remain exposed to protocol state-machine bugs, request smuggling, SSRF, algorithmic DoS, decompression bombs, and WebView bridge flaws:

- **HTTP/2, HPACK & Play DFE (`:library:network`, `:appstore`):** `PooledHttpEngine` (RFC 9113 HTTP/2 multiplexing and trailers, RFC 7541 HPACK header/Huffman decoding, TLS ALPN pooling, `RedirectCredentialPolicy`) and `:appstore`'s pure-Kotlin Play DFE protobuf client.
- **TLS 1.3 (`:watch` `watch_tls`):** Sans-I/O RFC 8446 TLS 1.3 client (`HelloRetryRequest`, mutual client certs, RFC 5705/8446 `export_keying_material`) handling local LAN wireless ADB pairing traffic.
- **JS plugin sandbox (`:uniflix` `uniflix_js` + `JsPluginEngine`):** Executes untrusted user-installed JS plugins/addons under wall-clock, call-stack, and 128 MiB heap caps with SSRF/private-IP and redirect-downgrade checks; exposed to interpreter DoS, sandbox logic flaws, and SSRF bypasses.
- **Git & Smart HTTP v1 (`:code` `code_git`):** Parses untrusted remote Git packfiles, objects, refs, and Smart HTTP v1 responses routed via `library/jni-http` and `NativeHttpBridge`.
- **Stripe REST checkout (`:fooddelivery`, `:globalesim`, `:travel`):** Handles live card PAN/CVC and `client_secret` in memory against `api.stripe.com` (`POST /v1/payment_methods`, `POST /v1/payment_intents/{id}/confirm`); exposed to accidental logging, `SavedState` persistence, or response-parsing bugs.
- **Document, image, and filter parsers:** `lopdf`, `hayro*`, `ttf-parser`, image decoders (`:pdf`, `:books`, `:photos`), and `adblock` (`:web`) parse untrusted files and web inputs.
- **WebView surfaces:**
  - `:web`: full browser running untrusted web content and service workers (`adblock` filtering, per-origin consent prompts for WebUSB, WebSerial, WebHID, Web Bluetooth, Web NFC, and Web MIDI, plus LAN access prompts).
  - `:shop`: UCP Embedded Checkout loading external merchant `continue_url` (and `shop.app`) with an origin-scoped `WebViewCompat.addWebMessageListener` bridge.
  - `:library:ui`: conditional 3DS redirect WebView loading bank ACS URLs when Stripe returns `next_action.redirect_to_url`.
  - `:uniflix`: `ArkoseChallengeDialog` loading provider challenge hosts.
  - `:code`: HTML/JS preview WebView with JavaScript enabled for HTML/JS files.
- *Open gap:* Expand property and corpus fuzzing across HPACK, HTTP/2 frames, `watch_tls` handshake parsing, `uniflix_js` parsing/evaluation, and `code_git` packfile parsing, alongside adversarial review on WebView bridge changes.

---

## 5. Data-at-Rest and Runtime Hardening Gaps

- **Android FBE (`fscrypt`) AFU, root, and TEE boundaries:** Room databases (`:library:room` on OS `androidx.sqlite:sqlite-framework`) and app Credential-Encrypted (CE) directories rely on Android File-Based Encryption (`fscrypt`) tied to the lockscreen credential. In After-First-Unlock (AFU) state, a rooted device, kernel compromise, or weak/budget TEE can read CE files directly; `:passwords` (`VaultCrypto` + `VaultSession` backed by per-use biometric-bound Keystore keys and a non-secret autofill metadata index) and `:photos` `VaultRepository` (Photos Secure Folder) add an extra user-gated encryption layer for their vault secrets.
