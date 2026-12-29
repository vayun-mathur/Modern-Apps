# AGENTS.md — library/seccomp/ (':library:seccomp')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `library/seccomp/` + allowed shared modules. Do not root-scan.

- Gradle: :library:seccomp / dir: library/seccomp/
- Package roots present: (seccomp-BPF allowlist library — `com.vayunmathur.library.seccomp` package)
- Entry files: SeccompInitProvider.kt + SeccompSandbox.kt + SeccompPolicy.kt + SeccompNative.kt (no MainActivity/Route — library)
- Deps: `:library:log` (added by `common-conventions-library`)
- Metadata: metadata_data/library-seccomp.md (absent — libraries have none by design)
- Rust: yes (`ma_seccomp` pure-Rust cdylib, zero C/`cc` deps) / screenshotTest: no

## Overview
**Purpose:** Repo-wide pure-Rust seccomp-BPF explicit syscall allowlist automatically installed in every Android app at process startup (`common-conventions-app` + `common-conventions-wear` both wire `implementation(project(":library:seccomp"))`).
**How it works:**
- `SeccompInitProvider` (merged from `src/main/AndroidManifest.xml`, `android:initOrder="1000"`) runs before other `ContentProvider`s and `Application.onCreate`, resolves the hosting app's capability bitmask from its `PackageManager` requested permissions (`SeccompPolicy.resolveForPackage`), and installs the compiled BPF filter atomically across all threads via `seccomp(SECCOMP_SET_MODE_FILTER, SECCOMP_FILTER_FLAG_TSYNC, &prog)`.
- **Rule 1 (Single-architecture lock):** `seccomp_data.arch` mismatch immediately returns `SECCOMP_RET_KILL_PROCESS` (eliminates 32-bit compat syscall layer on 64-bit devices).
- **Rule 2 (Explicit allowlist):** Binary search over coalesced contiguous syscall ranges for `aarch64`, `arm` (`armeabi-v7a`), and `x86_64`, excluding high-risk kernel attack surface (`bpf`, `perf_event_open`, `unshare`, `setns`, `pivot_root`, `ptrace`, `io_uring_*`, `process_vm_*`, `pidfd_getfd`, `splice`/`vmsplice`/`tee`, `io_*`, `*xattr*`, `mlock*`, `execveat`, `clone3`, `keyctl`, `mount`, `reboot`, `*module`, `set*uid*`/`set*gid*`, etc.). Unlisted syscalls terminate with `SECCOMP_RET_TRAP` (`SIGSYS` with exact `si_syscall` in tombstones) or `SECCOMP_RET_KILL_PROCESS` when `FLAG_KILL_ON_VIOLATION` is set.
- **Rule 3 (Per-app `socket()` domain restriction):** Offline apps allow `AF_UNIX` only; apps with `INTERNET` allow `AF_UNIX`, `AF_INET`, `AF_INET6`, `AF_NETLINK`; apps with Bluetooth permissions additionally allow `AF_BLUETOOTH`. `socketpair()` allows `AF_UNIX` only.
- **Rule 4 (`clone()` namespace block):** Rejects any `CLONE_NEW*` namespace creation bit (`CLONE_NEWNS | CLONE_NEWUTS | CLONE_NEWIPC | CLONE_NEWUSER | CLONE_NEWPID | CLONE_NEWNET | CLONE_NEWCGROUP | CLONE_NEWTIME`).
- **Rule 5 (`IsolatedWorker` profile):** `SeccompSandbox.installIsolatedWorker()` installs an ultra-tight ~35-syscall allowlist with no `socket`/`openat`/`execve`/`clone`, Binder-only `ioctl`, and no `PROT_EXEC` on `mmap`/`mprotect`.
- **Host JVM / Robolectric safety:** `SeccompNative.isAndroidRuntime` skips loading `libma_seccomp.so` outside Android ART (`hostTests = false, affectsTestBatching = false` in `rustNativeLib`), keeping unit-test runners unfiltered and non-Rust app test batching (`forkEvery = 20`) untouched.
**Diagnostics:** Registers a `"seccomp"` contributor in `RageshakeContributors` reporting arch, profile, capabilities, and BPF instruction count.

## Key files
### Kotlin
- `com/vayunmathur/library/seccomp/SeccompInitProvider.kt` — startup `ContentProvider` (`initOrder="1000"`)
- `com/vayunmathur/library/seccomp/SeccompSandbox.kt` — public facade, idempotent install status, rageshake contributor
- `com/vayunmathur/library/seccomp/SeccompPolicy.kt` — capability flags and `PackageManager` permission derivation
- `com/vayunmathur/library/seccomp/SeccompNative.kt` — sole guarded `NativeLoader` JNI wrapper
### Rust (`src/main/rust/`)
- `src/bpf.rs` — `#![forbid(unsafe_code)]` Linux `SockFilter` ABI, opcodes, constants, static validator
- `src/policy.rs` — `#![forbid(unsafe_code)]` architectures, capability flags, profiles, masks
- `src/syscalls_{aarch64,arm,x86_64}.rs` — `#![forbid(unsafe_code)]` explicit allowlists per ABI
- `src/compiler.rs` — `#![forbid(unsafe_code)]` symbolic IR, range coalescing, balanced BST emitter
- `src/install.rs` — narrowly isolated `#[allow(unsafe_code)]` `prctl(PR_SET_NO_NEW_PRIVS)` + `seccomp(TSYNC)` install boundary
- `src/jni.rs` — `#![forbid(unsafe_code)]` `jni_fn!` exports for `SeccompNative`
- `src/vm.rs` — `#![forbid(unsafe_code)]` exact cBPF VM simulator
- `tests/bpf_exhaustive.rs` — exhaustive Layer 1 cBPF VM proof across all 3 arches & profiles
- `tests/kernel_enforcement.rs` — real Linux kernel Layer 2 `SIGSYS` + `TSYNC` proof

## Verify (this module only)
```
cargo test -p ma_seccomp
cargo clippy -p ma_seccomp --all-targets -- -D warnings
cargo fmt -p ma_seccomp -- --check
./gradlew :library:seccomp:testDevUnitTest :library:seccomp:lint :library:seccomp:detekt :library:seccomp:ktlintCheck
```
