# Attack Surface

Technical reference for Modern-Apps' memory-safety, process-isolation, kernel-syscall, network/WebView, at-rest storage, and diagnostics security posture across all 81 app modules (80 Android app APKs plus `:communicate-dev`).

> **Hardening-wave status:** Reflects the architecture on `main` (including merged `feat/seccomp-ioctl` `dcf0dd681`, `feat/watch-rust-tls` `02a2fe49b`, and `feat/reduce-own-rust-unsafe`) plus the remaining active hardening branches (`feat/appstore-own-play`, `feat/remove-sqlcipher`, `feat/isolate-signal-webrtc`, `feat/rust-transitive-unsafe`, and native Compose Stripe REST checkout). Where an item is open or partially verified, that status is stated explicitly.

---

## 1. Native Code and Memory-Safety Posture

- **Zero C/C++ in Modern-Apps Rust `.so` libraries:** Every shipped Android `.so` built from this workspace is pure Rust with zero C/C++ compilation units and zero `cc` build-script crates (`cargo tree` verified). The only C code in the repository is standalone ESP32 hardware firmware under `firmware/`, which is never linked into any Android APK.
- **Third-party native footprint:** **80 of 81** Android app modules ship **zero** third-party native C/C++ `.so` libraries (after removing C `libquickjs.so`, C++ BoringSSL `libconscrypt_jni.so`, C `libsqlcipher.so`, C `om-file-format-sys`, and 10 C `tree-sitter-*` grammars). Only `:communicate` / `:communicate-dev` ships third-party native libraries (`org.signal:libsignal-android` and `org.signal:ringrtc-android`), both process-isolated (Section 2).
- **ARM Memory Tagging Extension (MTE):** `:library:log`'s merged manifest (`library/log/src/main/AndroidManifest.xml`) enables `android:memtagMode="async"` across all apps — activating asymmetric hardware memory tagging (synchronous tag checks on reads, asynchronous on writes) on `FEAT_MTE3` devices such as Pixel 8+ with async fallback on `MTE2` hardware. Promoting to `memtagMode="sync"` (synchronous write faults) is tracked as an optional stricter posture where performance budgets permit.
- **Workspace Rust safety lints:** Root `Cargo.toml` enforces `unsafe_code = "deny"`, `unsafe_op_in_unsafe_fn = "deny"`, `unwrap_used = "deny"`, `expect_used = "deny"`, `panic = "deny"`, `indexing_slicing = "deny"`, and release `panic = "abort"`.
- **First-party Rust `unsafe` reduction (landed on `main`):** `feat/reduce-own-rust-unsafe` eliminated **438 avoidable `unsafe` constructs** (`-60.9%` across the 9 target crates; `-41.8%` across all first-party Rust): `maps` 124→5, `games/kart` 160→68, `library/avatar` 161→72, `games/voxels` 109→40, `library/map` 133→76, `networklocation` 20→9, and both `camera` and `measure` reduced to **0 (`#![forbid(unsafe_code)]`)**.
- **Remaining Rust `unsafe` taxonomy:**
  - *Hardware graphics / compute FFI:* Vulkan (`ash`), GLES/EGL (`glow` / raw GL bindings) in `library/map` (76), `library/ml`, `library/avatar` (72), `games/kart` (68), `games/voxels` (40), and `maps` (5).
  - *Audited OS / JNI / file-mapping shims:* `memmap2` file-backed `mmap` in `pdf` (avoids O(file-size) heap copies on large PDFs) and `library/map` (avoids per-tile syscalls over multi-GB `.mamaps` archives); narrowly isolated `#[allow(unsafe_code)]` kernel install and async-signal-safe `SIGSYS` trap boundaries in `library/seccomp` (`src/install.rs`, `src/trap.rs`); JNI marshaling boundaries in `library/jni-bridge`, `library/e2ee-p2p`, and `networklocation` (9).
  - *Hardware SIMD crypto:* Standard constant-time/SIMD primitives inside audited RustCrypto / `curve25519-dalek` crates.
  - *Eliminated raw-pointer parsing:* Ad-hoc raw-pointer/transmute parsing is eliminated from `maps`, `camera` (`#![forbid(unsafe_code)]`), `measure` (`#![forbid(unsafe_code)]`), `pdf` (JPEG2000 migrated from `openjp2`'s 482 `unsafe` sites + 8 FFI callbacks to `#![forbid(unsafe_code)]` `hayro-jpeg2000`), and `vpn` (`zerocopy` replaced with safe explicit LE/BE byte-slice reads and writes).

---

## 2. Process Isolation

- **`:communicate` / `:communicate-dev` third-party native isolation:**
  - `org.signal:libsignal-android` runs inside an `android:isolatedProcess="true"` service locked down by `:library:seccomp`'s `IsolatedWorker` profile (36 syscalls, Binder-only `ioctl`, zero network sockets, zero filesystem access, no `PROT_EXEC`). Even a memory-safety compromise inside Signal cryptographic/envelope parsing cannot read app databases, SharedPreferences, files, or open network connections directly.
  - `org.signal:ringrtc-android` runs in a dedicated `android:process=":webrtc"` process, separating remote RTP/SRTP/ICE/DTLS/codec packet parsing from the main UI process and local message store.
- **WebView renderer isolation:** All `WebView` instances (browser tabs, conditional 3DS redirect challenges, Shop Embedded Checkout, Arkose challenges, Code previews) execute web content and JavaScript inside Android's OS-managed isolated Chromium renderer process.

---

## 3. Kernel Syscall Attack Surface (`:library:seccomp`)

Every Android app automatically links `:library:seccomp` (`common-conventions-app` and `common-conventions-wear`). Its `SeccompInitProvider` (`android:initOrder="1000"`) runs before other `ContentProvider`s and `Application.onCreate`, derives capability bits from `PackageManager` (`SeccompPolicy.resolveForPackage`), calls `prctl(PR_SET_NO_NEW_PRIVS, 1)`, and installs a compiled pure-Rust cBPF filter atomically across all threads via `seccomp(SECCOMP_SET_MODE_FILTER, SECCOMP_FILTER_FLAG_TSYNC, &prog)`.

### Filter Architecture

- **Rule 1 — Single-architecture lock:** Any mismatch against the compiled `AUDIT_ARCH_*` immediately returns `SECCOMP_RET_KILL_PROCESS`, eliminating the 32-bit compat syscall table on 64-bit kernels.
- **Rule 2 — Balanced BST explicit allowlist:** Contiguous allowed syscall numbers are coalesced into ranges and emitted as a balanced binary search tree for `aarch64`, `arm` (`armeabi-v7a`), and `x86_64`, keeping every jump offset well below cBPF's 255-instruction `u8` limit. All unlisted and high-risk syscalls (`bpf`, `perf_event_open`, `unshare`, `setns`, `pivot_root`, `ptrace`, `io_uring_*`, `process_vm_writev`, `pidfd_*`, `landlock_*`, `vmsplice`, `tee`, `execveat`, `clone3`, `keyctl`, `mount`, `reboot`, `*module`, `set*uid*`/`set*gid*`, etc.) hard-deny via `SECCOMP_RET_TRAP` (or `SECCOMP_RET_KILL_PROCESS` with `FLAG_KILL_ON_VIOLATION`).

### `App` Profile

Once `mlock`/`munlock` (`APP_MLOCK`) are removed with SQLCipher, the `aarch64` `App` profile permits **150 unconditional + 7 conditional = 157 syscalls** for offline apps (**162** when `ALLOW_NET` or `ALLOW_BLUETOOTH` enables the 5 `APP_NET_SOCKETS` syscalls):

- **Capability-scoped `socket()` and socket syscalls:**
  - Offline apps permit `socket()` with `AF_UNIX` only, hard-deny server/batch socket syscalls (`bind`, `listen`, `accept4`, `recvmmsg`, `sendmmsg`), and restrict `sendto`/`recvfrom` to NULL peer addresses (`args[4] == 0`, connected-socket IPC for `InputChannel`/`LocalSocket`).
  - `ALLOW_NET` (`INTERNET` permission) adds `AF_INET`, `AF_INET6`, `AF_NETLINK`, `APP_NET_SOCKETS`, and unrestricted `sendto`/`recvfrom`.
  - `ALLOW_BLUETOOTH` (Bluetooth permissions) adds `AF_BLUETOOTH`, `APP_NET_SOCKETS`, and unrestricted `sendto`/`recvfrom`.
  - `socketpair()` permits `AF_UNIX` only across all apps.
- **`clone()` namespace blocking:** Rejects any `CLONE_NEW*` bit (`CLONE_NEWNS | CLONE_NEWUTS | CLONE_NEWIPC | CLONE_NEWUSER | CLONE_NEWPID | CLONE_NEWNET | CLONE_NEWCGROUP | CLONE_NEWTIME`), blocking unprivileged user/network/mount namespace escapes.
- **15-opcode `prctl()` allowlist:** Permits only the 15 verified Android/Bionic/ART/HWUI/Binder/`debuggerd` opcodes (`PR_SET_PDEATHSIG`, `PR_{GET,SET}_DUMPABLE`, `PR_{SET,GET}_NAME`, `PR_{GET,SET}_SECCOMP`, `PR_{SET,GET}_NO_NEW_PRIVS`, `PR_CAP_AMBIENT`, `PR_PAC_RESET_KEYS`, `PR_{SET,GET}_TAGGED_ADDR_CTRL`, `PR_SET_VMA`, `PR_SET_PTRACER`); unlisted options and non-zero upper-32-bit `args[0]` on 64-bit ABIs return `SECCOMP_RET_ERRNO(EINVAL)`.
- **Dangerous and hardware-gated `ioctl()` filtering (landed on `main`, `dcf0dd681`):** Inspects low 32 bits of `cmd` (`args[1]`, matching Linux `unsigned int cmd` so upper-32-bit smuggling is blocked):
  - Always hard-denied: `TIOCSTI` (`0x5412`), `TIOCLINUX` (`0x541C`), `FIBMAP`, `FIGETBSZ`, `KVM` (`0xAE`), `VHOST` (`0xAF`), `BLK*` (`0x12`), `LOOP_*` (`0x4C`), `DM_*` (`0xFD`), `SG_*` (`0x22`), `CDROM*` (`0x53`), `PPPIOC*` (`0x74`), `FD*` (`0x02`), `EXT4`/`F2FS` shutdown (`0x587D`), dangerous `'f'` filesystem/ext4/fscrypt admin ranges (`0x6602..=0x662C`), and dangerous `F2FS_IOC_*` admin ranges.
  - Explicitly preserved: `FS_IOC_GETFLAGS`, fs-verity (`0x6685..=0x6687`), Android `libsqlite.so` F2FS feature-probe and atomic-write ioctls (`F2FS_IOC_GET_FEATURES`, `START`/`COMMIT`/`ABORT_ATOMIC_WRITE`, `START_ATOMIC_REPLACE`), benign TTY ioctls, Binder, GPU/DRM, dma-buf, ashmem, sync, and `UFFDIO`.
  - Capability-gated: `TUN*` (`0x54C8..=0x54E5`) behind `ALLOW_VPN`, `USBDEVFS` (`'U'` `0x55`) behind `ALLOW_USB`, and V4L2 `VIDIOC_*` (`'V'` `0x56`) behind `ALLOW_CAMERA`.
- **`ENOSYS` soft-deny tier:** 22 verified cold-path probe/fallback syscalls on `aarch64` (`fchown`, `process_vm_readv`, `mincore`, `capset`, `splice`, `sendfile`, `copy_file_range`, `userfaultfd`, `sched_setscheduler`, `setsid`, and the 12 `*xattr` syscalls) return `SECCOMP_RET_ERRNO(ENOSYS)` so the kernel handler never runs while libc/ART/frameworks take their fallback path without `SIGSYS`.
- **Async-signal-safe `SIGSYS` forensics:** In default `SECCOMP_RET_TRAP` mode, `src/trap.rs` installs a `SA_SIGINFO | SA_RESETHAND | SA_ONSTACK` handler that formats `arch`, `syscall`, `si_arch`, `arg0`, `arg1`, `pc`, `profile`, and `flags` on a fixed stack buffer (zero heap allocations, zero locks), writes `<filesDir>/crashes/seccomp_last_trap.txt` via raw `openat`/`write`/`close`, chains to Android's `debuggerd` handler so tombstones and `ApplicationExitInfo` stay intact, and terminates with `SIGSYS`. `:library:rageshake` bundles `crashes/seccomp_last_trap.txt` and `RageshakeContributors` reports the active seccomp status.

### `IsolatedWorker` Profile

`SeccompSandbox.installIsolatedWorker()` installs a **36-syscall** allowlist on `aarch64` (33 unconditional + 3 conditional):

- `ioctl` restricted strictly to Binder (`'b'` `0x62`).
- `mmap` and `mprotect` reject `PROT_EXEC` (no JIT/shellcode mapping).
- Zero `socket`, zero `openat`/filesystem, zero `execve`, zero `clone`, zero `prctl`, and zero soft-deny tier (100% hard-deny on every unlisted syscall).

### Multi-Layer Seccomp Verification

1. **Layer 0 — Static ELF binary verifier (`scripts/verify_seccomp_binaries.py`):** Parses `syscalls_{aarch64,arm,x86_64}.rs` directly and scans every `.so` across `arm64-v8a`, `armeabi-v7a`, and `x86_64` via Android NDK `llvm-nm` + `llvm-objdump` to assert 0 hard-denied libc imports, 0 hard-denied or unresolved `syscall()` call sites, and 0 raw inline `svc`/`syscall` instructions outside `libma_seccomp.so`.
2. **Layer 1 — Exhaustive cBPF VM simulation (`tests/bpf_exhaustive.rs`):** Proves 4-way dispatch (`ALLOW` / `ENOSYS` / `EINVAL` / `TRAP`|`KILL_PROCESS`) across all three architectures, profiles, and capability combinations, including a full 65,536-value `ioctl` `(type << 8) | nr` sweep against the reference oracle.
3. **Layer 2 — Real Linux kernel enforcement (`tests/kernel_enforcement.rs`, `kernel_tightenings.rs`, `kernel_sigsys_forensics.rs`):** Installs filters into live forked Linux processes to prove `TSYNC`, `prctl` `EINVAL`, `ENOSYS`, blocked/capability-gated `ioctl`, offline socket restrictions, and `SIGSYS` forensic capture + `debuggerd` chaining.
4. **Layer 3 — Android emulator verification:** Live-verified on **Android 36** (`x86_64` KVM emulator) across 8 representative apps (`notes`, `pdf`, `camera`, `vpn`, `web`, `code` terminal, `maps`, `games/voxels` — `Seccomp_filters: 2`, 0 `SIGSYS` traps). **Open gap:** A systematic live emulator sweep across **Android 12–15 (API 31–35)** has not yet been executed (Section 6).

---

## 4. Network, TLS, WebView, and Protocol Logic Surface

- **Centralized pinned transport (`:library:network`):** Every app routes HTTP/WS calls through `NetworkClient` initialized with the narrowest `TrustBundle`:
  - `FIRST_PARTY` (6 Cloudflare Universal SSL DER roots), `STANDARD` (15 DER roots), `EXTENDED` (19 DER roots), `SYSTEM` (platform store, only for user-entered arbitrary hosts), and `ESIM` (platform store + `gsma-rsp2-root-ci1.der`, where the eUICC itself still enforces mutual authentication against its CI PKI).
  - Redirect handling uses a stateless `RedirectCredentialPolicy` with a `crossedOrigin` latch that strips `Authorization`/`Cookie` headers on cross-origin hops.
  - `NetworkClient` emits **zero** project-identifying `User-Agent` headers.
- **Pure-Kotlin HTTP/2, HPACK, unary gRPC, and Play DFE:**
  - `PooledHttpEngine` implements RFC 9113 HTTP/2 multiplexing, RFC 7541 HPACK (canonical Huffman trie with strict EOS/padding checks and never-indexed credential headers), and single-flight TLS + ALPN (`h2`/`http/1.1`) pooling with fail-closed HTTPS hostname verification (`endpointIdentificationAlgorithm = "HTTPS"` + SNI).
  - `:appstore` implements unary gRPC-over-HTTP/2 (`GrpcHttp2Client` with bounded gzip deframing and HTTP/2 trailer `grpc-status` validation) and its own pure-Kotlin Google Play DFE client on top of `:library:network`.
- **Pure-Rust TLS 1.3 (`:watch`, landed on `main`, `02a2fe49b`):** `watch_tls` (`libwatch_tls.so`, `#![forbid(unsafe_code)]`) implements a sans-I/O RFC 8446 TLS 1.3 client (`AES-128-GCM`, `AES-256-GCM`, `ChaCha20-Poly1305`, X25519/P-256 with HelloRetryRequest, DNS-only SNI, mutual client certs) and raw-byte RFC 5705/8446 `export_keying_material` for local wireless ADB pairing — completely replacing ~2.7 MB C++ BoringSSL (`libconscrypt_jni.so`), live-verified against OpenSSL 3.5.10 `s_server -tls1_3`.
- **Native Compose Material 3 Stripe checkout (`:fooddelivery`, `:globalesim`, `:travel`):** Replaces `com.stripe:stripe-android` (and transitive OkHttp) with a lean native Compose Material 3 card sheet + pure-Kotlin Stripe REST client (`POST /v1/payment_methods` + `POST /v1/payment_intents/{id}/confirm` over `:library:network` to `api.stripe.com`, zero `js.stripe.com` card entry). Card numbers and `client_secret` stay strictly in memory (never persisted to `SavedState` or logs). A locked-down 3DS redirect WebView opens **only** when Stripe returns `next_action.redirect_to_url`.
- **Pure-Rust JS plugin sandbox (`:uniflix`):** `uniflix_js` (`#![forbid(unsafe_code)]`) enforces a shared wall-clock deadline across load + invoke, cross-thread atomic cancellation, a Drop-tracked 128 MiB live heap cap, a call-stack depth cap, and prototype-pollution guards. Kotlin's `JsPluginEngine` enforces SSRF/private-IP and redirect-downgrade blocks, Widevine CDM session caps, and bounded config persistence.
- **Hardened WebView surfaces:**
  - **Conditional 3DS redirect (`:library:ui`):** Instantiated only when Stripe's REST confirmation returns `next_action.redirect_to_url`, with fail-closed SSL error handling, no file/content access, and session/cache cleanup on release.
  - **Shop Embedded Checkout (`:shop`):** `allowFileAccess = false`, `allowContentAccess = false`, `MIXED_CONTENT_NEVER_ALLOW`, public-HTTPS navigation guard, fail-closed SSL handling, and origin-scoped `WebViewCompat.addWebMessageListener`.
  - **Browser (`:web`):** Bundled-filter Brave Shields (`adblock` crate) applied to both `WebViewClient` and `ServiceWorkerClient`, fingerprint farbling, LAN safety prompts, per-origin consent sheets for W3C hardware/platform APIs (WebUSB, WebSerial, WebHID, Web Bluetooth, Web NFC, Web MIDI), private-tab isolation, and `app_webview/` excluded from backup.
  - **Code Preview (`:code`):** Disables file/content access, network loads, DOM storage, and WebView navigation; enables JavaScript only for HTML/JS preview (never Markdown).

---

## 5. Data at Rest, End-to-End Encryption, and Diagnostics Privacy

- **OS File-Based Encryption (`fscrypt`) vs. SQLCipher trade-off:** Android encrypts every app's Credential-Encrypted (CE) data directory at rest with hardware-bound `fscrypt` keys tied to the user's lockscreen credential. With auto-managed SQLCipher databases, the SQLite passphrase was stored in CE `secure_prefs` wrapped by a non-auth Android Keystore key (`db_no_auth_key`), which unwraps automatically once the device is unlocked — providing minimal confidentiality gain over OS FBE while adding ~6 MB of native C SQLite/OpenSSL attack surface and requiring `mlock`/`munlock` in seccomp. Moving `:library:room` to Android OS `androidx.sqlite:sqlite-framework` with a verified one-time SQLCipher v4 migrator removes that native attack surface while preserving OS FBE and per-app backup exclusion rules (`data_extraction_rules.xml`).
- **User-password-encrypted vault (`:photos` `VaultRepository`):** The Photos Secure Folder retains explicit user-password encryption separate from OS FBE, keeps its vault excluded from cloud backup, and unlocks only after user authentication.
- **Biometric key mirroring trade-off (`:passwords` — open hardening opportunity):** In `:passwords`, biometric unlock in `MainActivity` decrypts the biometric-bound Keystore key and then **mirrors** the vault passphrase into the non-auth Keystore alias `db_no_auth_key` via `DatabaseHelper` so background components (`PasswordAutofillService`, `PasskeyCredentialService`, `CableService`, `KdbxSyncWorker`) can open the vault without displaying a biometric prompt. Although `db_no_auth_key` is hardware-backed/non-exportable and cloud backup is disabled (`allowBackup="false"`, deny-all `data_extraction_rules.xml`), any execution within the `:passwords` UID after device unlock can unwrap `db_no_auth_key` without a fresh biometric check.
- **Post-quantum and OpenPGP E2EE:**
  - `:library:e2ee-p2p` provides FIPS 203 `ML-KEM-768` key encapsulation, FIPS 204 `ML-DSA-65` signatures, HKDF-SHA256, and AES-256-GCM content encryption for `:everysync`, `:findfamily`, `:office`, `:games:voxels`, and `:backup`. First-party relays (`api.maproj.org`) handle ciphertext only, and peers verify identities via safety numbers / invite fingerprints.
  - `:library:e2ee-openpgp` provides pure-Rust RFC 9580 OpenPGP (`rPGP`) for `:securemail`, with Keystore-wrapped private keys and metadata-only watch sync (decrypted content and encrypted sender addresses never leave the phone).
- **Offline, PQC-encrypted diagnostics (`:library:rageshake`):**
  - Zero network, storage, or location permissions; apps never upload diagnostic reports directly. Users save or share `rageshake-<timestamp>.zip` manually at `git.maproj.org/rageshake`.
  - **Default-on ML-KEM-768 encryption (`MARSPQC1`):** With `encryptReport = true` (checked by default), all sensitive entries (description, screenshot, attachments, UI state, system info, logs, logcat, crash/ANR/seccomp traces) are zipped and encrypted into `payload.enc` using FIPS 203 ML-KEM-768 + SHA-256 KDF + AES-256-GCM against the embedded recipient SPKI public key (private key stays off-device). The outer zip exposes only minimal routing metadata (`appPackage`, `category`, `formFactor`, crash/ANR flags). Encryption failures fail closed and never fall back to plaintext; window screenshots via `PixelCopy` are skipped on `FLAG_SECURE` screens.

---

## 6. Residual Risks and Open Hardening Roadmap

| Area | Residual Risk | Planned Mitigation / Next Step |
| :--- | :--- | :--- |
| **`:communicate` RingRTC (`:webrtc`)** | `org.signal:ringrtc-android` bundles C++/Rust WebRTC media, ICE, DTLS, and codec parsers exposed to remote peers' packets. Process isolation (`:webrtc`) limits blast radius to calling state rather than the main message DB, but the `:webrtc` process still requires `ALLOW_NET` and audio/camera IPC. | Audit whether `:webrtc` can drop further permissions/syscalls or run tighter media-codec constraints; track upstream Signal security releases closely. |
| **GPU driver `ioctl`s & `execve` in `App` profile** | UI apps must reach vendor GPU/DRM drivers (Mali, Adreno, PowerVR) via `ioctl`, which remain a historically fertile kernel-exploit surface on Android SoCs. `execve` remains in `APP_UNCONDITIONAL` because Android's `debuggerd` / `crash_dump64` invokes it on crash. | Keep dangerous non-GPU `ioctl` families blocked; evaluate whether non-GPU background services can use narrower seccomp profiles; monitor Android's `crash_dump` mechanics for `execve` reduction. |
| **Custom protocol & JS/WebView logic bugs** | Replacing C/C++ and large third-party SDKs with pure-Kotlin/pure-Rust engines (HTTP/2, HPACK, unary gRPC, Play DFE, Stripe REST client, `watch_tls`, `uniflix_js`, 3DS/UCP WebView bridges) eliminates memory-corruption classes, but protocol state-machine bugs, request smuggling, DoS, or bridge-validation flaws remain possible. | Expand fuzzing (property/corpus fuzzers on HPACK, HTTP/2 frames, `watch_tls` handshake parser, `uniflix_js` parser/evaluator) and adversarial security review on every parser or WebView bridge change. |
| **`:passwords` `db_no_auth_key` mirror** | Mirroring the biometric-unlocked passphrase into a non-auth Keystore key weakens the biometric boundary for background UID compromise after device unlock. | Replace the mirror with an in-memory session key + explicit per-use biometric-bound Keystore auth on autofill/passkey/caBLE unlock, backed by a non-secret domain/RP-ID index for autofill suggestion matching. |
| **Android 12–15 seccomp live coverage** | `:library:seccomp` is exhaustively VM-tested, Linux-kernel-tested, static-ELF-verified, and live-verified on Android 36, but older Android 12–15 (API 31–35) Bionic/ART/HWUI builds can emit slightly different syscall sequences on cold paths. | Run a full automated launch-and-exercise sweep across API 31, 32, 33, 34, and 35 emulators and confirm zero unexpected `SIGSYS` traps (`crashes/seccomp_last_trap.txt`). |
| **ARM MTE write-check strictness** | `:library:log` currently sets `android:memtagMode="async"` (asymmetric on `FEAT_MTE3`, async on `MTE2`), leaving out-of-bounds writes detected asynchronously rather than faulting synchronously at the offending store. | Benchmark `android:memtagMode="sync"` on Pixel 8+/9+ hardware across heavy native apps (`maps`, `photos`, `games/voxels`, `games/kart`, `openassistant`) and promote where frame-time impact is acceptable. |
