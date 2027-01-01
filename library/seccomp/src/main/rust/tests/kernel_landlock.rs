#![allow(unsafe_code)]
//! Real Linux kernel Landlock filesystem sandbox tests.
//!
//! Forks isolated child processes to verify:
//! - On kernels with `CONFIG_SECURITY_LANDLOCK=y` (ABI >= 1): restricting a child to
//!   `allowed_dir` permits reading/writing inside `allowed_dir`, skips non-existent paths
//!   gracefully, and blocks opening files inside sibling `forbidden_dir` with `EACCES`.
//! - On kernels without Landlock (`ENOSYS` / `EOPNOTSUPP`): `enforce_rules` and
//!   `install_current_process_with_landlock_and_trap` degrade cleanly to
//!   `LandlockStatus::Unsupported` without failing seccomp installation.
//! - Ordering proof: running Landlock before seccomp allows Landlock setup to complete
//!   while leaving `landlock_*` syscalls returning `ENOSYS` once seccomp is active.

#![cfg(target_os = "linux")]

use ma_seccomp::landlock::{
    build_android_rules, clamp_rule_access, enforce_rules, handled_access_fs_for_abi, probe_abi,
    LandlockRule, LandlockStatus, ABI_V1_FS_MASK, ABI_V2_FS_MASK, ABI_V3_FS_MASK, ABI_V5_FS_MASK,
    ACCESS_DEV_RW, ACCESS_FS_IOCTL_DEV, ACCESS_FS_MAKE_REG, ACCESS_FS_READ_DIR,
    ACCESS_FS_READ_FILE, ACCESS_FS_REFER, ACCESS_FS_TRUNCATE, ACCESS_RO_EXEC, ACCESS_RW_DIR,
    ANDROID_READ_ONLY_PATHS, ANDROID_SHARED_STORAGE_PATHS, SYS_LANDLOCK_CREATE_RULESET,
};
use ma_seccomp::{
    install_current_process_with_landlock_and_trap, InstallOutcome, LandlockConfig, PolicyFlags,
    SeccompProfile,
};
use std::fs;
use std::path::PathBuf;
use std::sync::atomic::{AtomicU64, Ordering};

static TEST_COUNTER: AtomicU64 = AtomicU64::new(0);

#[derive(Debug, PartialEq, Eq)]
enum ChildExit {
    Exited(i32),
    Signaled(i32),
}

fn run_in_fork<F: FnOnce()>(child_fn: F) -> Result<ChildExit, String> {
    // SAFETY: Isolated single-threaded fork; child immediately runs test logic and `_exit`s.
    let pid = unsafe { libc::fork() };
    if pid < 0 {
        return Err(format!("fork failed: {}", std::io::Error::last_os_error()));
    }
    if pid == 0 {
        child_fn();
        // SAFETY: Immediate child exit without running parent destructors.
        unsafe { libc::_exit(0) };
    }

    let mut status: libc::c_int = 0;
    loop {
        // SAFETY: Waiting on the child `pid` created immediately above.
        let waited = unsafe { libc::waitpid(pid, &mut status, 0) };
        if waited == pid {
            break;
        }
        if waited < 0 {
            let err = std::io::Error::last_os_error();
            if err.raw_os_error() == Some(libc::EINTR) {
                continue;
            }
            return Err(format!("waitpid failed: {err}"));
        }
    }

    if libc::WIFEXITED(status) {
        Ok(ChildExit::Exited(libc::WEXITSTATUS(status)))
    } else if libc::WIFSIGNALED(status) {
        Ok(ChildExit::Signaled(libc::WTERMSIG(status)))
    } else {
        Err(format!("unexpected wait status: 0x{status:x}"))
    }
}

fn make_temp_dir(label: &str) -> Result<PathBuf, String> {
    let seq = TEST_COUNTER.fetch_add(1, Ordering::Relaxed);
    let dir = std::env::temp_dir()
        .join(format!("ma-seccomp-landlock-{label}-{}-{seq}", std::process::id()));
    fs::create_dir_all(&dir).map_err(|e| format!("create_dir_all({dir:?}) failed: {e}"))?;
    Ok(dir)
}

#[test]
fn forked_landlock_enforces_allowed_vs_forbidden_dir_or_degrades_gracefully() -> Result<(), String>
{
    let root = make_temp_dir("enforce")?;
    let allowed = root.join("allowed_dir");
    let forbidden = root.join("forbidden_dir");
    fs::create_dir_all(&allowed).map_err(|e| e.to_string())?;
    fs::create_dir_all(&forbidden).map_err(|e| e.to_string())?;

    let allowed_existing = allowed.join("seed.txt");
    let allowed_created = allowed.join("created.txt");
    let forbidden_secret = forbidden.join("secret.txt");
    fs::write(&allowed_existing, b"allowed-ok").map_err(|e| e.to_string())?;
    fs::write(&forbidden_secret, b"forbidden-secret").map_err(|e| e.to_string())?;

    let host_abi = probe_abi();
    let allowed_str = allowed.to_string_lossy().into_owned();
    let nonexistent = root.join("does_not_exist_12345").to_string_lossy().into_owned();

    let exit = run_in_fork(|| {
        let rules = [
            LandlockRule { path: &allowed_str, access: ACCESS_RW_DIR },
            LandlockRule { path: &nonexistent, access: ACCESS_RO_EXEC },
        ];
        let status = enforce_rules(&rules);
        match host_abi {
            Ok(expected_abi) => {
                match status {
                    LandlockStatus::Enforced { abi, rules_added } => {
                        if abi != expected_abi || rules_added != 1 {
                            // SAFETY: Distinct child failure code.
                            unsafe { libc::_exit(20) };
                        }
                    }
                    _ => {
                        // SAFETY: Distinct child failure code.
                        unsafe { libc::_exit(21) };
                    }
                }
                // Reading & writing inside `allowed_dir` must succeed.
                if fs::read(&allowed_existing).ok().as_deref() != Some(b"allowed-ok") {
                    // SAFETY: Distinct child failure code.
                    unsafe { libc::_exit(22) };
                }
                if fs::write(&allowed_created, b"written-under-landlock").is_err() {
                    // SAFETY: Distinct child failure code.
                    unsafe { libc::_exit(23) };
                }
                if fs::read(&allowed_created).ok().as_deref() != Some(b"written-under-landlock") {
                    // SAFETY: Distinct child failure code.
                    unsafe { libc::_exit(24) };
                }
                // Opening a file inside sibling `forbidden_dir` must fail with EACCES.
                match fs::File::open(&forbidden_secret) {
                    Ok(_) => {
                        // SAFETY: Distinct child failure code (Landlock failed to block).
                        unsafe { libc::_exit(25) };
                    }
                    Err(err) if err.raw_os_error() == Some(libc::EACCES) => {}
                    Err(_) => {
                        // SAFETY: Distinct child failure code (unexpected errno).
                        unsafe { libc::_exit(26) };
                    }
                }
            }
            Err(errno) if errno == libc::ENOSYS || errno == libc::EOPNOTSUPP => {
                if status != LandlockStatus::Unsupported {
                    // SAFETY: Distinct child failure code.
                    unsafe { libc::_exit(30) };
                }
            }
            Err(_) => {
                // SAFETY: Unexpected probe error.
                unsafe { libc::_exit(31) };
            }
        }
    })?;

    let _ = fs::remove_dir_all(&root);
    assert_eq!(exit, ChildExit::Exited(0));
    Ok(())
}

#[test]
fn landlock_installs_before_seccomp_and_seccomp_blocks_landlock_afterward() -> Result<(), String> {
    let root = make_temp_dir("ordering")?;
    let writable = root.to_string_lossy().into_owned();
    let host_abi = probe_abi();

    let exit = run_in_fork(|| {
        let cfg = LandlockConfig { writable_paths: vec![writable], allow_shared_storage: false };
        let res = install_current_process_with_landlock_and_trap(
            SeccompProfile::App(PolicyFlags::OFFLINE),
            None,
            Some(&cfg),
        );
        if !matches!(res, Ok(InstallOutcome::Installed { .. })) {
            // SAFETY: Distinct child failure code.
            unsafe { libc::_exit(40) };
        }
        match host_abi {
            Ok(abi) => {
                if !ma_seccomp::landlock::is_enforced()
                    || ma_seccomp::landlock::current_abi() != abi
                {
                    // SAFETY: Distinct child failure code.
                    unsafe { libc::_exit(41) };
                }
            }
            Err(errno) if errno == libc::ENOSYS || errno == libc::EOPNOTSUPP => {
                if ma_seccomp::landlock::is_enforced() || ma_seccomp::landlock::current_abi() != 0 {
                    // SAFETY: Distinct child failure code.
                    unsafe { libc::_exit(42) };
                }
            }
            Err(_) => {
                // SAFETY: Distinct child failure code.
                unsafe { libc::_exit(43) };
            }
        }
        // After seccomp is installed, `landlock_create_ruleset` must return ENOSYS
        // (intercepted by seccomp before reaching the kernel).
        // SAFETY: Intentional probe verifying seccomp blocks `landlock_*` post-init.
        let rc = unsafe { libc::syscall(SYS_LANDLOCK_CREATE_RULESET, 0usize, 0usize, 1u32) };
        if rc != -1 || std::io::Error::last_os_error().raw_os_error() != Some(libc::ENOSYS) {
            // SAFETY: Distinct child failure code.
            unsafe { libc::_exit(44) };
        }
    })?;

    let _ = fs::remove_dir_all(&root);
    assert_eq!(exit, ChildExit::Exited(0));
    Ok(())
}

#[test]
fn abi_bitmask_clamping_covers_v0_through_v6() {
    assert_eq!(handled_access_fs_for_abi(0), 0);
    assert_eq!(handled_access_fs_for_abi(1), 0x1FFF);
    assert_eq!(handled_access_fs_for_abi(1), ABI_V1_FS_MASK);
    assert_eq!(handled_access_fs_for_abi(1) & ACCESS_FS_REFER, 0);
    assert_eq!(handled_access_fs_for_abi(1) & ACCESS_FS_TRUNCATE, 0);
    assert_eq!(handled_access_fs_for_abi(1) & ACCESS_FS_IOCTL_DEV, 0);

    assert_eq!(handled_access_fs_for_abi(2), 0x3FFF);
    assert_eq!(handled_access_fs_for_abi(2), ABI_V2_FS_MASK);
    assert_ne!(handled_access_fs_for_abi(2) & ACCESS_FS_REFER, 0);
    assert_eq!(handled_access_fs_for_abi(2) & ACCESS_FS_TRUNCATE, 0);

    assert_eq!(handled_access_fs_for_abi(3), 0x7FFF);
    assert_eq!(handled_access_fs_for_abi(3), ABI_V3_FS_MASK);
    assert_ne!(handled_access_fs_for_abi(3) & ACCESS_FS_TRUNCATE, 0);
    assert_eq!(handled_access_fs_for_abi(3) & ACCESS_FS_IOCTL_DEV, 0);

    assert_eq!(handled_access_fs_for_abi(4), ABI_V3_FS_MASK);

    assert_eq!(handled_access_fs_for_abi(5), 0xFFFF);
    assert_eq!(handled_access_fs_for_abi(5), ABI_V5_FS_MASK);
    assert_ne!(handled_access_fs_for_abi(5) & ACCESS_FS_IOCTL_DEV, 0);

    assert_eq!(handled_access_fs_for_abi(6), ABI_V5_FS_MASK);
}

#[test]
fn rule_access_clamps_to_handled_mask_and_inode_kind() {
    let v1 = handled_access_fs_for_abi(1);
    let dir_v1 = clamp_rule_access(ACCESS_RW_DIR, v1, true);
    assert_eq!(dir_v1 & ACCESS_FS_REFER, 0);
    assert_eq!(dir_v1 & ACCESS_FS_TRUNCATE, 0);
    assert_ne!(dir_v1 & ACCESS_FS_READ_DIR, 0);
    assert_ne!(dir_v1 & ACCESS_FS_MAKE_REG, 0);

    let v5 = handled_access_fs_for_abi(5);
    let file_v5 = clamp_rule_access(ACCESS_RW_DIR, v5, false);
    assert_ne!(file_v5 & ACCESS_FS_READ_FILE, 0);
    assert_ne!(file_v5 & ACCESS_FS_TRUNCATE, 0);
    assert_eq!(file_v5 & ACCESS_FS_READ_DIR, 0);
    assert_eq!(file_v5 & ACCESS_FS_MAKE_REG, 0);
    assert_eq!(file_v5 & ACCESS_FS_REFER, 0);

    let dev_v5 = clamp_rule_access(ACCESS_DEV_RW, v5, true);
    assert_ne!(dev_v5 & ACCESS_FS_IOCTL_DEV, 0);
    assert_eq!(dev_v5 & ACCESS_FS_MAKE_REG, 0);
}

#[test]
fn android_policy_gates_shared_storage_and_deduplicates_writable_paths() {
    let writable = vec![
        "/data/user/0/com.vayunmathur.calculator".to_owned(),
        "  ".to_owned(),
        "/data/user/0/com.vayunmathur.calculator".to_owned(),
        "/data/user/0/com.vayunmathur.calculator/cache".to_owned(),
    ];

    let private_rules = build_android_rules(&writable, false);
    assert_eq!(private_rules.len(), ANDROID_READ_ONLY_PATHS.len() + 1 + 2);
    assert!(private_rules.iter().any(|r| r.path == "/system" && r.access == ACCESS_RO_EXEC));
    assert!(private_rules.iter().any(|r| r.path == "/dev" && r.access == ACCESS_DEV_RW));
    assert!(private_rules
        .iter()
        .any(|r| r.path == "/data/user/0/com.vayunmathur.calculator" && r.access == ACCESS_RW_DIR));
    for &shared in ANDROID_SHARED_STORAGE_PATHS {
        assert!(!private_rules.iter().any(|r| r.path == shared));
    }

    let shared_rules = build_android_rules(&writable, true);
    assert_eq!(shared_rules.len(), private_rules.len() + ANDROID_SHARED_STORAGE_PATHS.len());
    for &shared in ANDROID_SHARED_STORAGE_PATHS {
        assert!(shared_rules.iter().any(|r| r.path == shared && r.access == ACCESS_RW_DIR));
    }
}
