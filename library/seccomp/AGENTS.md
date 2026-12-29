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
- **Rule 2 (Explicit allowlist + `ENOSYS` soft-deny tier):** Balanced binary search over coalesced contiguous syscall ranges for `aarch64`, `arm` (`armeabi-v7a`), and `x86_64`. High-risk kernel attack surface (`bpf`, `perf_event_open`, `unshare`, `setns`, `pivot_root`, `ptrace`, `io_uring_*`, `process_vm_writev`, `pidfd_getfd`, `vmsplice`/`tee`, `io_*`, `fchownat`, `*xattrat`, `mlock2`/`mlockall`, `execveat`, `clone3`, `keyctl`, `mount`, `reboot`, `*module`, `set*uid*`/`set*gid*`, etc.) and all unlisted syscalls hard-deny with `SECCOMP_RET_TRAP` (`SIGSYS` with exact `si_syscall` in tombstones) or `SECCOMP_RET_KILL_PROCESS` when `FLAG_KILL_ON_VIOLATION` is set. In the `App` profile only, verified cold-path probe/fallback syscalls (`fchown` + `fchown32` on arm, `process_vm_readv`, `mincore`, `capset`, `splice`, and the 12 `*xattr` syscalls `get/lget/fget/set/lset/fset/list/llist/flist/remove/lremove/fremovexattr`) soft-deny with `SECCOMP_RET_ERRNO(ENOSYS)` (`SECCOMP_RET_ERRNO_BASE | 38`) so the kernel never executes those handlers while callers take their built-in `ENOSYS` fallback without `SIGSYS`.
- **Rule 3 (Per-app `socket()` domain restriction):** Offline apps allow `AF_UNIX` only; apps with `INTERNET` allow `AF_UNIX`, `AF_INET`, `AF_INET6`, `AF_NETLINK`; apps with Bluetooth permissions additionally allow `AF_BLUETOOTH`. `socketpair()` allows `AF_UNIX` only.
- **Rule 4 (`clone()` namespace block):** Rejects any `CLONE_NEW*` namespace creation bit (`CLONE_NEWNS | CLONE_NEWUTS | CLONE_NEWIPC | CLONE_NEWUSER | CLONE_NEWPID | CLONE_NEWNET | CLONE_NEWCGROUP | CLONE_NEWTIME`).
- **Rule 5 (`IsolatedWorker` profile):** `SeccompSandbox.installIsolatedWorker()` installs an ultra-tight ~35-syscall allowlist with no `socket`/`openat`/`execve`/`clone`, Binder-only `ioctl`, no `PROT_EXEC` on `mmap`/`mprotect`, and 100% hard-deny (no `ENOSYS` soft-deny tier) for all unlisted syscalls.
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
- `src/syscalls_{aarch64,arm,x86_64}.rs` — `#![forbid(unsafe_code)]` explicit allowlists and `APP_SOFT_DENY_ENOSYS` cold-path probe tables per ABI
- `src/compiler.rs` — `#![forbid(unsafe_code)]` symbolic IR, range coalescing, balanced BST emitter (allow + `ENOSYS` soft-deny)
- `src/install.rs` — narrowly isolated `#[allow(unsafe_code)]` `prctl(PR_SET_NO_NEW_PRIVS)` + `seccomp(TSYNC)` install boundary
- `src/jni.rs` — `#![forbid(unsafe_code)]` `jni_fn!` exports for `SeccompNative`
- `src/vm.rs` — `#![forbid(unsafe_code)]` exact cBPF VM simulator
- `tests/bpf_exhaustive.rs` — exhaustive Layer 1 cBPF VM 3-way partition proof (`ALLOW` / `ERRNO(ENOSYS)` / `TRAP`|`KILL_PROCESS`) across all 3 arches & profiles
- `tests/kernel_enforcement.rs` — real Linux kernel Layer 2 `ENOSYS`, `SIGSYS`, and `TSYNC` proof
### Verification scripts
- `scripts/verify_seccomp_binaries.py` — static ELF binary verifier (`llvm-nm` + `llvm-objdump`) checking all `.so` libraries across `arm64-v8a`, `armeabi-v7a`, and `x86_64` against `syscalls_*.rs` for 0 hard-denied imports, 0 hard-denied/unresolved `syscall()` sites, and 0 raw inline `svc`/`syscall` instructions outside `libma_seccomp.so`

## Verify (this module only)
```
cargo test --locked -p ma_seccomp
cargo clippy --locked -p ma_seccomp --all-targets -- -D warnings
cargo fmt -p ma_seccomp -- --check
bash scripts/lint_rust_length.sh --strict
python3 scripts/verify_seccomp_binaries.py
./gradlew :library:seccomp:testDevUnitTest :library:seccomp:lint :library:seccomp:detekt :library:seccomp:ktlintCheck -PformFactor=phone
```
