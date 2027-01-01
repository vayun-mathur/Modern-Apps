#![allow(unsafe_code)]
//! Zero-dependency, pure-Rust Linux Landlock filesystem sandbox (`landlock(7)`).
//!
//! Uses raw Linux syscalls (`SYS_landlock_create_ruleset = 444`,
//! `SYS_landlock_add_rule = 445`, `SYS_landlock_restrict_self = 446` — identical
//! across `aarch64`, `arm`, and `x86_64`) with strict ABI probing (`v1`..`v5`) so
//! kernels without Landlock (`ENOSYS` / `EOPNOTSUPP`) degrade cleanly to
//! [`LandlockStatus::Unsupported`].
//!
//! **Critical ordering:** Enforce Landlock **before** installing the seccomp-BPF
//! filter so `landlock_*` syscalls run during startup and remain disallowed
//! (`ENOSYS`) by seccomp for the rest of the process lifetime.

use crate::bpf::FixedBuf;
use crate::install::last_errno;
use core::sync::atomic::{AtomicBool, AtomicU32, Ordering};

/// Linux `landlock_create_ruleset(2)` syscall number (`aarch64`, `arm`, `x86_64`).
pub const SYS_LANDLOCK_CREATE_RULESET: libc::c_long = 444;
/// Linux `landlock_add_rule(2)` syscall number (`aarch64`, `arm`, `x86_64`).
pub const SYS_LANDLOCK_ADD_RULE: libc::c_long = 445;
/// Linux `landlock_restrict_self(2)` syscall number (`aarch64`, `arm`, `x86_64`).
pub const SYS_LANDLOCK_RESTRICT_SELF: libc::c_long = 446;

const LANDLOCK_CREATE_RULESET_VERSION: u32 = 1 << 0;
const LANDLOCK_RULE_PATH_BENEATH: u32 = 1;
const PR_SET_NO_NEW_PRIVS: libc::c_int = 38;

// ---- Landlock filesystem access flags (<linux/landlock.h>) ----

/// `LANDLOCK_ACCESS_FS_EXECUTE` (ABI v1): execute a file.
pub const ACCESS_FS_EXECUTE: u64 = 1 << 0;
/// `LANDLOCK_ACCESS_FS_WRITE_FILE` (ABI v1): open a file with write access.
pub const ACCESS_FS_WRITE_FILE: u64 = 1 << 1;
/// `LANDLOCK_ACCESS_FS_READ_FILE` (ABI v1): open a file with read access.
pub const ACCESS_FS_READ_FILE: u64 = 1 << 2;
/// `LANDLOCK_ACCESS_FS_READ_DIR` (ABI v1): open a directory or list its content.
pub const ACCESS_FS_READ_DIR: u64 = 1 << 3;
/// `LANDLOCK_ACCESS_FS_REMOVE_DIR` (ABI v1): remove an empty directory or rename one.
pub const ACCESS_FS_REMOVE_DIR: u64 = 1 << 4;
/// `LANDLOCK_ACCESS_FS_REMOVE_FILE` (ABI v1): unlink or rename a file.
pub const ACCESS_FS_REMOVE_FILE: u64 = 1 << 5;
/// `LANDLOCK_ACCESS_FS_MAKE_CHAR` (ABI v1): create a character device node.
pub const ACCESS_FS_MAKE_CHAR: u64 = 1 << 6;
/// `LANDLOCK_ACCESS_FS_MAKE_DIR` (ABI v1): create a directory.
pub const ACCESS_FS_MAKE_DIR: u64 = 1 << 7;
/// `LANDLOCK_ACCESS_FS_MAKE_REG` (ABI v1): create a regular file.
pub const ACCESS_FS_MAKE_REG: u64 = 1 << 8;
/// `LANDLOCK_ACCESS_FS_MAKE_SOCK` (ABI v1): create a Unix domain socket.
pub const ACCESS_FS_MAKE_SOCK: u64 = 1 << 9;
/// `LANDLOCK_ACCESS_FS_MAKE_FIFO` (ABI v1): create a named pipe.
pub const ACCESS_FS_MAKE_FIFO: u64 = 1 << 10;
/// `LANDLOCK_ACCESS_FS_MAKE_BLOCK` (ABI v1): create a block device node.
pub const ACCESS_FS_MAKE_BLOCK: u64 = 1 << 11;
/// `LANDLOCK_ACCESS_FS_MAKE_SYM` (ABI v1): create a symbolic link.
pub const ACCESS_FS_MAKE_SYM: u64 = 1 << 12;
/// `LANDLOCK_ACCESS_FS_REFER` (ABI v2, Linux 5.19+): link or rename across directories.
pub const ACCESS_FS_REFER: u64 = 1 << 13;
/// `LANDLOCK_ACCESS_FS_TRUNCATE` (ABI v3, Linux 6.2+): truncate a file (`truncate`/`O_TRUNC`).
pub const ACCESS_FS_TRUNCATE: u64 = 1 << 14;
/// `LANDLOCK_ACCESS_FS_IOCTL_DEV` (ABI v5, Linux 6.10+): `ioctl(2)` on device nodes.
pub const ACCESS_FS_IOCTL_DEV: u64 = 1 << 15;

/// All filesystem rights defined in Landlock ABI v1 (Linux 5.13+).
pub const ABI_V1_FS_MASK: u64 = ACCESS_FS_EXECUTE
    | ACCESS_FS_WRITE_FILE
    | ACCESS_FS_READ_FILE
    | ACCESS_FS_READ_DIR
    | ACCESS_FS_REMOVE_DIR
    | ACCESS_FS_REMOVE_FILE
    | ACCESS_FS_MAKE_CHAR
    | ACCESS_FS_MAKE_DIR
    | ACCESS_FS_MAKE_REG
    | ACCESS_FS_MAKE_SOCK
    | ACCESS_FS_MAKE_FIFO
    | ACCESS_FS_MAKE_BLOCK
    | ACCESS_FS_MAKE_SYM;

/// All filesystem rights defined in Landlock ABI v2 (Linux 5.19+).
pub const ABI_V2_FS_MASK: u64 = ABI_V1_FS_MASK | ACCESS_FS_REFER;
/// All filesystem rights defined in Landlock ABI v3 & v4 (Linux 6.2+ / 6.7+).
pub const ABI_V3_FS_MASK: u64 = ABI_V2_FS_MASK | ACCESS_FS_TRUNCATE;
/// All filesystem rights defined in Landlock ABI v5+ (Linux 6.10+).
pub const ABI_V5_FS_MASK: u64 = ABI_V3_FS_MASK | ACCESS_FS_IOCTL_DEV;

/// Subset of filesystem rights valid on non-directory inodes (files and device nodes).
pub const ACCESS_FILE_ONLY_MASK: u64 = ACCESS_FS_EXECUTE
    | ACCESS_FS_WRITE_FILE
    | ACCESS_FS_READ_FILE
    | ACCESS_FS_TRUNCATE
    | ACCESS_FS_IOCTL_DEV;

/// Read-only + execute access for Android system, APEX, runtime, and `/proc`/`/sys` paths.
pub const ACCESS_RO_EXEC: u64 = ACCESS_FS_READ_FILE | ACCESS_FS_READ_DIR | ACCESS_FS_EXECUTE;

/// Device-node access for Android `/dev` (Binder, ashmem, dma-buf, GPU, `/dev/null`, `/dev/urandom`).
///
/// Omits `EXECUTE`, `REMOVE_*`, `MAKE_*`, and `REFER`; `ioctl(2)` commands remain further
/// filtered by the seccomp-BPF `ioctl` table.
pub const ACCESS_DEV_RW: u64 = ACCESS_FS_READ_FILE
    | ACCESS_FS_READ_DIR
    | ACCESS_FS_WRITE_FILE
    | ACCESS_FS_TRUNCATE
    | ACCESS_FS_IOCTL_DEV;

/// Read-write directory access for app-private data and conditional shared storage.
///
/// Omits `EXECUTE`, `MAKE_CHAR`, `MAKE_BLOCK`, and `IOCTL_DEV`.
pub const ACCESS_RW_DIR: u64 = ACCESS_FS_READ_FILE
    | ACCESS_FS_WRITE_FILE
    | ACCESS_FS_READ_DIR
    | ACCESS_FS_REMOVE_DIR
    | ACCESS_FS_REMOVE_FILE
    | ACCESS_FS_MAKE_DIR
    | ACCESS_FS_MAKE_REG
    | ACCESS_FS_MAKE_SOCK
    | ACCESS_FS_MAKE_FIFO
    | ACCESS_FS_MAKE_SYM
    | ACCESS_FS_REFER
    | ACCESS_FS_TRUNCATE;

/// Android system and runtime directories granted read-only + execute access when present.
pub const ANDROID_READ_ONLY_PATHS: &[&str] = &[
    "/system",
    "/system_ext",
    "/vendor",
    "/product",
    "/apex",
    "/odm",
    "/linkerconfig",
    "/etc",
    "/data/misc/zoneinfo",
    "/data/app",
    "/data/dalvik-cache",
    "/data/resource-cache",
    "/data/fonts",
    "/proc",
    "/sys",
];

/// Android device directory granted device R/W + `IOCTL_DEV` (no creation/removal/exec).
pub const ANDROID_DEV_PATHS: &[&str] = &["/dev"];

/// Android shared external storage roots granted only when `allow_shared_storage` is `true`.
pub const ANDROID_SHARED_STORAGE_PATHS: &[&str] = &["/storage", "/sdcard", "/mnt"];

static LANDLOCK_DONE: AtomicBool = AtomicBool::new(false);
static LANDLOCK_ENFORCED: AtomicBool = AtomicBool::new(false);
static LANDLOCK_ABI: AtomicU32 = AtomicU32::new(0);

/// Minimal ABI-stable `struct landlock_ruleset_attr` (8 bytes: `handled_access_fs` only).
///
/// Passing `size = 8` works across every Landlock kernel from ABI v1 (Linux 5.13) through
/// v6+ without risking `E2BIG` on older kernels.
#[repr(C)]
struct LandlockRulesetAttr {
    handled_access_fs: u64,
}

/// Kernel `struct landlock_path_beneath_attr` (`__attribute__((packed))`, exact size 12 bytes).
#[repr(C, packed)]
struct LandlockPathBeneathAttr {
    allowed_access: u64,
    parent_fd: i32,
}

struct OwnedFd(libc::c_int);

impl Drop for OwnedFd {
    fn drop(&mut self) {
        if self.0 >= 0 {
            // SAFETY: `self.0` is an open file descriptor owned exclusively by this wrapper.
            unsafe {
                let _ = libc::close(self.0);
            }
        }
    }
}

/// Single filesystem path rule to attach to a Landlock ruleset.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct LandlockRule<'a> {
    /// Filesystem path to open with `O_PATH | O_CLOEXEC`. Non-existent paths are skipped.
    pub path: &'a str,
    /// Requested `LANDLOCK_ACCESS_FS_*` bits (clamped to the host kernel ABI and inode type).
    pub access: u64,
}

/// Outcome of probing and optionally enforcing a Linux Landlock filesystem ruleset.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum LandlockStatus {
    /// Landlock was enforced for the calling thread and future descendants.
    Enforced {
        /// Probed kernel Landlock ABI version (`>= 1`).
        abi: u32,
        /// Number of `LANDLOCK_RULE_PATH_BENEATH` rules attached before restriction.
        rules_added: usize,
    },
    /// Kernel does not support Landlock (`ENOSYS` / `EOPNOTSUPP`, kernel < 5.13 or LSM disabled).
    Unsupported,
    /// Landlock ruleset creation or enforcement failed unexpectedly with a Linux `errno`.
    Failed {
        /// Probed kernel Landlock ABI version (`0` if the ABI probe itself failed unexpectedly).
        abi: u32,
        /// Raw positive Linux `errno`.
        errno: i32,
    },
}

/// Return the exact `handled_access_fs` bitmask supported by Landlock ABI `abi_version`.
///
/// Returns `0` for `abi_version == 0` (unsupported). ABI v4 introduced TCP network rules
/// without adding filesystem bits, so v3 and v4 share [`ABI_V3_FS_MASK`]; ABI v5+ adds
/// `LANDLOCK_ACCESS_FS_IOCTL_DEV` ([`ABI_V5_FS_MASK`]).
#[must_use]
pub const fn handled_access_fs_for_abi(abi_version: u32) -> u64 {
    match abi_version {
        0 => 0,
        1 => ABI_V1_FS_MASK,
        2 => ABI_V2_FS_MASK,
        3 | 4 => ABI_V3_FS_MASK,
        _ => ABI_V5_FS_MASK,
    }
}

/// Clamp `requested` rule access bits to the ruleset's `handled` mask and target inode type.
///
/// Non-directory inodes reject directory-only rights (`READ_DIR`, `MAKE_*`, `REMOVE_*`, `REFER`)
/// with `EINVAL` in `landlock_add_rule(2)`, so those bits are masked off when `is_dir` is `false`.
#[must_use]
pub const fn clamp_rule_access(requested: u64, handled: u64, is_dir: bool) -> u64 {
    let base = requested & handled;
    if is_dir {
        base
    } else {
        base & ACCESS_FILE_ONLY_MASK
    }
}

const MAX_ANDROID_RULES: usize = 128;

fn build_android_rules_buf<'a>(
    writable_paths: impl Iterator<Item = &'a str>,
    allow_shared_storage: bool,
) -> FixedBuf<LandlockRule<'a>, MAX_ANDROID_RULES> {
    let mut rules = FixedBuf::new(LandlockRule { path: "", access: 0 });
    for &path in ANDROID_READ_ONLY_PATHS {
        let _ = rules.push(LandlockRule { path, access: ACCESS_RO_EXEC });
    }
    for &path in ANDROID_DEV_PATHS {
        let _ = rules.push(LandlockRule { path, access: ACCESS_DEV_RW });
    }
    let mut seen: FixedBuf<&'a str, MAX_ANDROID_RULES> = FixedBuf::new("");
    for raw in writable_paths {
        let trimmed = raw.trim();
        if !trimmed.is_empty() && !seen.as_slice().contains(&trimmed) {
            let _ = seen.push(trimmed);
            let _ = rules.push(LandlockRule { path: trimmed, access: ACCESS_RW_DIR });
        }
    }
    if allow_shared_storage {
        for &path in ANDROID_SHARED_STORAGE_PATHS {
            let _ = rules.push(LandlockRule { path, access: ACCESS_RW_DIR });
        }
    }
    rules
}

/// Build the ordered Android Landlock filesystem rules for an application process.
///
/// - System/runtime paths receive [`ACCESS_RO_EXEC`].
/// - `/dev` receives [`ACCESS_DEV_RW`].
/// - Non-empty deduplicated `writable_paths` receive [`ACCESS_RW_DIR`].
/// - `/storage`, `/sdcard`, and `/mnt` receive [`ACCESS_RW_DIR`] only when
///   `allow_shared_storage` is `true`.
#[cfg(not(all(target_os = "android", not(test))))]
#[must_use]
pub fn build_android_rules<'a>(
    writable_paths: &'a [String],
    allow_shared_storage: bool,
) -> Vec<LandlockRule<'a>> {
    build_android_rules_buf(writable_paths.iter().map(String::as_str), allow_shared_storage)
        .as_slice()
        .to_vec()
}

/// Probe the running kernel's highest supported Landlock ABI version.
///
/// Returns `Ok(abi)` (`>= 1`) when Landlock is enabled, or `Err(errno)` (`ENOSYS` / `EOPNOTSUPP`
/// when unavailable or disabled in the kernel's LSM list).
pub fn probe_abi() -> Result<u32, i32> {
    // SAFETY: `landlock_create_ruleset(NULL, 0, LANDLOCK_CREATE_RULESET_VERSION)` is a read-only
    // kernel query taking no pointers and returning either the positive ABI version or `-1`.
    let rc = unsafe {
        libc::syscall(SYS_LANDLOCK_CREATE_RULESET, 0usize, 0usize, LANDLOCK_CREATE_RULESET_VERSION)
    };
    if rc > 0 {
        return Ok(u32::try_from(rc).unwrap_or(u32::MAX));
    }
    Err(last_errno())
}

/// Create a Landlock ruleset for the host kernel's ABI, attach every existing path in `rules`
/// (skipping missing/inaccessible paths gracefully), set `PR_SET_NO_NEW_PRIVS`, and enforce
/// the ruleset on the calling thread and future descendants via `landlock_restrict_self(2)`.
#[must_use]
pub fn enforce_rules(rules: &[LandlockRule<'_>]) -> LandlockStatus {
    let abi = match probe_abi() {
        Ok(v) => v,
        Err(errno) if is_unsupported_errno(errno) => return LandlockStatus::Unsupported,
        Err(errno) => return LandlockStatus::Failed { abi: 0, errno },
    };

    let handled = handled_access_fs_for_abi(abi);
    if handled == 0 {
        return LandlockStatus::Unsupported;
    }

    let attr = LandlockRulesetAttr { handled_access_fs: handled };
    // SAFETY: `attr` is a valid `#[repr(C)]` `LandlockRulesetAttr` whose size is 8 bytes
    // (`handled_access_fs` only), valid for all Landlock ABI versions >= 1.
    let raw_ruleset_fd = unsafe {
        libc::syscall(
            SYS_LANDLOCK_CREATE_RULESET,
            core::ptr::addr_of!(attr),
            core::mem::size_of::<LandlockRulesetAttr>(),
            0u32,
        )
    };
    if raw_ruleset_fd < 0 {
        let errno = last_errno();
        return if is_unsupported_errno(errno) {
            LandlockStatus::Unsupported
        } else {
            LandlockStatus::Failed { abi, errno }
        };
    }
    let Some(ruleset_fd_i32) = syscall_fd_to_c_int(raw_ruleset_fd) else {
        return LandlockStatus::Failed { abi, errno: libc::EINVAL };
    };
    let ruleset_fd = OwnedFd(ruleset_fd_i32);

    let mut rules_added = 0usize;
    for rule in rules {
        if add_path_rule(ruleset_fd.0, rule.path, rule.access, handled) {
            rules_added += 1;
        }
    }

    // SAFETY: `prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0)` takes scalar arguments only, is
    // idempotent, and is required before `landlock_restrict_self(2)` for unprivileged tasks.
    let prctl_rc = unsafe { libc::prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) };
    if prctl_rc != 0 {
        return LandlockStatus::Failed { abi, errno: last_errno() };
    }

    // SAFETY: `ruleset_fd.0` is an open Landlock ruleset file descriptor created above; flags = 0.
    let restrict_rc = unsafe { libc::syscall(SYS_LANDLOCK_RESTRICT_SELF, ruleset_fd.0, 0u32) };
    if restrict_rc != 0 {
        return LandlockStatus::Failed { abi, errno: last_errno() };
    }

    LandlockStatus::Enforced { abi, rules_added }
}

/// Enforce the Android application Landlock policy once per process from an iterator of
/// writable paths (zero heap allocations).
#[must_use]
pub(crate) fn install_android_once_iter<'a>(
    writable_paths: impl Iterator<Item = &'a str>,
    allow_shared_storage: bool,
) -> LandlockStatus {
    if LANDLOCK_DONE.load(Ordering::Acquire) {
        let abi = LANDLOCK_ABI.load(Ordering::Acquire);
        return if LANDLOCK_ENFORCED.load(Ordering::Acquire) {
            LandlockStatus::Enforced { abi, rules_added: 0 }
        } else {
            LandlockStatus::Unsupported
        };
    }

    let rules = build_android_rules_buf(writable_paths, allow_shared_storage);
    let status = enforce_rules(rules.as_slice());
    let (abi, enforced) = match status {
        LandlockStatus::Enforced { abi, .. } => (abi, true),
        LandlockStatus::Unsupported => (0, false),
        LandlockStatus::Failed { abi, .. } => (abi, false),
    };
    LANDLOCK_ABI.store(abi, Ordering::Release);
    LANDLOCK_ENFORCED.store(enforced, Ordering::Release);
    LANDLOCK_DONE.store(true, Ordering::Release);
    status
}

/// Enforce the Android application Landlock policy once per process and record diagnostics.
#[cfg(not(all(target_os = "android", not(test))))]
#[must_use]
pub fn install_android_once(
    writable_paths: &[String],
    allow_shared_storage: bool,
) -> LandlockStatus {
    install_android_once_iter(writable_paths.iter().map(String::as_str), allow_shared_storage)
}

/// Probed Landlock kernel ABI version recorded during startup (`0` if unsupported/not run).
#[must_use]
pub fn current_abi() -> u32 {
    LANDLOCK_ABI.load(Ordering::Acquire)
}

/// Whether Landlock filesystem restriction is actively enforced in this process.
#[must_use]
pub fn is_enforced() -> bool {
    LANDLOCK_ENFORCED.load(Ordering::Acquire)
}

fn add_path_rule(ruleset_fd: libc::c_int, path: &str, requested_access: u64, handled: u64) -> bool {
    const MAX_PATH_BUF: usize = 4096;
    let bytes = path.as_bytes();
    if bytes.is_empty() || bytes.len() >= MAX_PATH_BUF || bytes.contains(&0) {
        return false;
    }
    let mut cpath = [0u8; MAX_PATH_BUF];
    let Some(dst) = cpath.get_mut(..bytes.len()) else {
        return false;
    };
    dst.copy_from_slice(bytes);
    // SAFETY: `cpath` is a valid NUL-terminated path; `O_PATH | O_CLOEXEC` opens an inode handle
    // without requiring read/write permissions on the target or traversing contents.
    let raw_fd = unsafe {
        libc::openat(
            libc::AT_FDCWD,
            cpath.as_ptr().cast::<libc::c_char>(),
            libc::O_PATH | libc::O_CLOEXEC,
            0,
        )
    };
    if raw_fd < 0 {
        return false;
    }
    let parent = OwnedFd(raw_fd);

    // SAFETY: `st` is zero-initialized and `fstat` writes metadata for the open `O_PATH` fd.
    let is_dir = unsafe {
        let mut st: libc::stat = core::mem::zeroed();
        if libc::fstat(parent.0, core::ptr::addr_of_mut!(st)) != 0 {
            return false;
        }
        const S_IFMT_MASK: u32 = 0o170_000;
        const S_IFDIR_BITS: u32 = 0o040_000;
        (st.st_mode & S_IFMT_MASK) == S_IFDIR_BITS
    };

    let allowed = clamp_rule_access(requested_access, handled, is_dir);
    if allowed == 0 {
        return false;
    }

    let path_attr = LandlockPathBeneathAttr { allowed_access: allowed, parent_fd: parent.0 };
    // SAFETY: `ruleset_fd` and `parent.0` are valid open fds and `path_attr` is the exact
    // packed 12-byte kernel ABI struct `struct landlock_path_beneath_attr`.
    let rc = unsafe {
        libc::syscall(
            SYS_LANDLOCK_ADD_RULE,
            ruleset_fd,
            LANDLOCK_RULE_PATH_BENEATH,
            core::ptr::addr_of!(path_attr),
            0u32,
        )
    };
    rc == 0
}

const fn is_unsupported_errno(errno: i32) -> bool {
    errno == libc::ENOSYS || errno == libc::EOPNOTSUPP
}

#[cfg(target_pointer_width = "64")]
fn syscall_fd_to_c_int(raw: libc::c_long) -> Option<libc::c_int> {
    libc::c_int::try_from(raw).ok()
}

#[cfg(target_pointer_width = "32")]
const fn syscall_fd_to_c_int(raw: libc::c_long) -> Option<libc::c_int> {
    Some(raw)
}

#[cfg(test)]
mod tests {
    use super::{LandlockPathBeneathAttr, LandlockRulesetAttr};

    #[test]
    fn uapi_struct_sizes_match_linux_kernel_abi() {
        assert_eq!(core::mem::size_of::<LandlockRulesetAttr>(), 8);
        assert_eq!(core::mem::size_of::<LandlockPathBeneathAttr>(), 12);
    }
}
