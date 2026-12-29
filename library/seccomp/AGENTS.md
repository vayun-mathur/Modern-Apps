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
- `SeccompInitProvider` (merged from `src/main/AndroidManifest.xml`, `android:initOrder="1000"`) runs before other `ContentProvider`s and `Application.onCreate`, resolves the hosting app's capability bitmask from its `PackageManager` requested permissions and application `<meta-data>` (`SeccompPolicy.resolveForPackage`), and installs the compiled BPF filter atomically across all threads via `seccomp(SECCOMP_SET_MODE_FILTER, SECCOMP_FILTER_FLAG_TSYNC, &prog)`.
- **Rule 1 (Single-architecture lock):** `seccomp_data.arch` mismatch immediately returns `SECCOMP_RET_KILL_PROCESS` (eliminates 32-bit compat syscall layer on 64-bit devices).
- **Rule 2 (Explicit allowlist + capability-gated tables + `ENOSYS` soft-deny tier):** Balanced binary search over coalesced contiguous syscall ranges for `aarch64`, `arm` (`armeabi-v7a`), and `x86_64`, with a local `ALLOW` terminator after the allow-BST so every branch offset stays well below cBPF's 255-instruction `u8` limit. High-risk and unused kernel attack surface (`bpf`, `perf_event_open`, `unshare`, `setns`, `pivot_root`, `ptrace`, `io_uring_*`, `process_vm_writev`, `pidfd_*`, `landlock_*`, `sync`/`syncfs`, `setpgid`, `sched_setparam`/`sched_setattr`, `vmsplice`/`tee`, `io_*`, `fchownat`, `*xattrat`, `mlock2`/`mlockall`, `execveat`, `clone3`, `keyctl`, `mount`, `reboot`, `*module`, `set*uid*`/`set*gid*`, etc.) and all unlisted syscalls hard-deny with `SECCOMP_RET_TRAP` (`SIGSYS` with exact `si_syscall` in tombstones) or `SECCOMP_RET_KILL_PROCESS` when `FLAG_KILL_ON_VIOLATION` is set. `mlock`/`munlock` (`APP_MLOCK`) are gated behind `ALLOW_MLOCK` (auto-merged via `<meta-data android:name="com.vayunmathur.seccomp.ALLOW_MLOCK" android:value="true" />` from `:library:room` for SQLCipher apps only). In the `App` profile only, verified cold-path probe/fallback syscalls (`fchown` + `fchown32` on arm, `process_vm_readv`, `mincore`, `capset`, `splice`, `sendfile` + `sendfile64` on arm, `copy_file_range`, `userfaultfd`, `sched_setscheduler`, `setsid`, and the 12 `*xattr` syscalls `get/lget/fget/set/lset/fset/list/llist/flist/remove/lremove/fremovexattr`) soft-deny with `SECCOMP_RET_ERRNO(ENOSYS)` (`SECCOMP_RET_ERRNO_BASE | 38`) so the kernel never executes those handlers while callers take their built-in fallback without `SIGSYS`.
- **Rule 3 (Per-app socket domain & syscall restriction):** Offline apps allow `socket()` with `AF_UNIX` only, hard-deny server/batch socket syscalls (`APP_NET_SOCKETS`: `bind`, `listen`, `accept4`, `recvmmsg`, `sendmmsg`, plus `recvmmsg_time64` on `arm`), and restrict `sendto`/`recvfrom` to NULL peer address (`args[4] == 0`, connected-socket `send()`/`recv()` used by Android `InputChannel` and `LocalSocket`). Apps with `INTERNET` (`ALLOW_NET`) allow `AF_UNIX`, `AF_INET`, `AF_INET6`, `AF_NETLINK` plus `APP_NET_SOCKETS` and unrestricted `sendto`/`recvfrom`; apps with Bluetooth permissions (`ALLOW_BLUETOOTH`) allow `AF_BLUETOOTH` plus `APP_NET_SOCKETS` and unrestricted `sendto`/`recvfrom`. `socketpair()` allows `AF_UNIX` only.
- **Rule 4 (`clone()` namespace block & `prctl()` opcode allowlist):** `clone()` rejects any `CLONE_NEW*` namespace creation bit (`CLONE_NEWNS | CLONE_NEWUTS | CLONE_NEWIPC | CLONE_NEWUSER | CLONE_NEWPID | CLONE_NEWNET | CLONE_NEWCGROUP | CLONE_NEWTIME`). `prctl(option, ...)` allows only the 15 verified Android/Bionic/ART/HWUI/Binder/`debuggerd` opcodes (`APP_ALLOWED_PRCTL_OPS`: `PR_SET_PDEATHSIG`, `PR_{GET,SET}_DUMPABLE`, `PR_{SET,GET}_NAME`, `PR_{GET,SET}_SECCOMP`, `PR_{SET,GET}_NO_NEW_PRIVS`, `PR_CAP_AMBIENT`, `PR_PAC_RESET_KEYS`, `PR_{SET,GET}_TAGGED_ADDR_CTRL`, `PR_SET_VMA`, `PR_SET_PTRACER`) and returns `SECCOMP_RET_ERRNO(EINVAL)` (`SECCOMP_RET_ERRNO_BASE | 22`) for any unlisted option or non-zero upper-32-bit `args[0]` on 64-bit ABIs.
- **Rule 5 (`IsolatedWorker` profile):** `SeccompSandbox.installIsolatedWorker()` installs an ultra-tight ~35-syscall allowlist with no `socket`/`openat`/`execve`/`clone`/`prctl`, Binder-only `ioctl`, no `PROT_EXEC` on `mmap`/`mprotect`, and 100% hard-deny (no `ENOSYS`/`EINVAL` soft-deny tier) for all unlisted syscalls.
- **Host JVM / Robolectric safety:** `SeccompNative.isAndroidRuntime` skips loading `libma_seccomp.so` outside Android ART (`hostTests = false, affectsTestBatching = false` in `rustNativeLib`), keeping unit-test runners unfiltered and non-Rust app test batching (`forkEvery = 20`) untouched.
- **`SIGSYS` forensic trap recorder:** Before installing an `App` profile filter in default `SECCOMP_RET_TRAP` mode (when `FLAG_KILL_ON_VIOLATION` is not set), `SeccompSandbox.installForApp` ensures `<filesDir>/crashes/` exists and `ma_seccomp` (`src/trap.rs`) registers an async-signal-safe `SIGSYS` handler (`SA_SIGINFO | SA_RESETHAND | SA_ONSTACK`). On any seccomp trap, the handler formats `arch`, `syscall`, `si_arch`, `arg0`, `arg1`, `pc`, `profile`, and `flags` into a fixed stack buffer (zero heap allocation, zero locks), writes `<filesDir>/crashes/seccomp_last_trap.txt` via raw allowed syscalls (`openat`, `write`, `close`), chains to the saved prior `SIGSYS` handler (preserving Android `debuggerd` tombstones and `ApplicationExitInfo` traces with the original `siginfo_t`/`ucontext_t`), and unconditionally terminates the process with `SIGSYS` (`SIG_DFL` + unblock + `raise(SIGSYS)` + `_exit` backstop).
**Diagnostics:** Registers a `"seccomp"` contributor in `RageshakeContributors` reporting arch, profile, capabilities, BPF instruction count, and any persisted `last_trap=...` record from `<filesDir>/crashes/seccomp_last_trap.txt` (which `:library:rageshake` also bundles directly under `crashes/seccomp_last_trap.txt`).

## Key files
### Kotlin
- `com/vayunmathur/library/seccomp/SeccompInitProvider.kt` — startup `ContentProvider` (`initOrder="1000"`)
- `com/vayunmathur/library/seccomp/SeccompSandbox.kt` — public facade, idempotent install status, rageshake contributor
- `com/vayunmathur/library/seccomp/SeccompPolicy.kt` — capability flags and `PackageManager` permission derivation
- `com/vayunmathur/library/seccomp/SeccompNative.kt` — sole guarded `NativeLoader` JNI wrapper
### Rust (`src/main/rust/`)
- `src/bpf.rs` — `#![forbid(unsafe_code)]` Linux `SockFilter` ABI, opcodes, constants, static validator
- `src/policy.rs` — `#![forbid(unsafe_code)]` architectures, capability flags, profiles, masks
- `src/syscalls_{aarch64,arm,x86_64}.rs` — `#![forbid(unsafe_code)]` explicit allowlists, `APP_NET_SOCKETS`, `APP_MLOCK`, and `APP_SOFT_DENY_ENOSYS` cold-path probe tables per ABI
- `src/compiler.rs` — `#![forbid(unsafe_code)]` symbolic IR, range coalescing, balanced BST emitter (allow + conditional `socket`/`socketpair`/`clone`/`prctl`/offline-`sendto`/`recvfrom` + `ENOSYS` soft-deny)
- `src/install.rs` — narrowly isolated `#[allow(unsafe_code)]` `prctl(PR_SET_NO_NEW_PRIVS)` + `seccomp(TSYNC)` install boundary
- `src/trap.rs` — narrowly isolated `#[allow(unsafe_code)]` async-signal-safe `SIGSYS` forensic trap recorder (`openat`/`write`/`close` to `<filesDir>/crashes/seccomp_last_trap.txt`, `debuggerd` chaining, guaranteed `SIGSYS` termination)
- `src/jni.rs` — `#![forbid(unsafe_code)]` `jni_fn!` exports for `SeccompNative`
- `src/vm.rs` — `#![forbid(unsafe_code)]` exact cBPF VM simulator
- `tests/bpf_exhaustive.rs` — exhaustive Layer 1 cBPF VM 4-way dispatch proof (`ALLOW` / `ERRNO(ENOSYS)` / `ERRNO(EINVAL)` for unlisted `prctl` / `TRAP`|`KILL_PROCESS`) across all 3 arches & profiles
- `tests/kernel_enforcement.rs` + `tests/kernel_tightenings.rs` + `tests/kernel_sigsys_forensics.rs` — real Linux kernel Layer 2 `prctl` `EINVAL`, `ENOSYS`, `mlock` scoping, offline socket trim, `SIGSYS` forensic trap recording + `debuggerd` handler chaining, and `TSYNC` proof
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
