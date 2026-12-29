#![allow(unsafe_code)]
//! Async-signal-safe `SIGSYS` forensic trap recorder for `SECCOMP_RET_TRAP`.
//!
//! Registered before installing the seccomp-BPF filter (only when `DenyAction::Trap`
//! is active for the `App` profile). On a seccomp trap, writes a compact, PII-free
//! key=value record to the pre-configured path using raw allowed syscalls only
//! (`openat`, `write`, `close`), chains to any previous `SIGSYS` handler (such as
//! Android's `debuggerd_signal_handler`) with the original `siginfo_t` and `ucontext_t`,
//! and unconditionally terminates the process with `SIGSYS` (`SIG_DFL` + unblock +
//! `raise(SIGSYS)` + `_exit` backstop) so security is never weakened.

use crate::policy::SeccompArch;
use core::cell::UnsafeCell;
use core::sync::atomic::{AtomicBool, AtomicI32, AtomicU32, Ordering};

/// Maximum UTF-8 byte length of the pre-configured forensic trap file path
/// (excluding the trailing NUL terminator).
pub const MAX_TRAP_PATH_LEN: usize = 511;

const TRAP_PATH_BUF_LEN: usize = MAX_TRAP_PATH_LEN + 1;
const RECORD_BUF_LEN: usize = 256;

/// Wrapper allowing lock-free static storage initialized once before seccomp installation
/// and read inside the async-signal-safe `SIGSYS` handler.
struct SignalStatic<T>(UnsafeCell<T>);

// SAFETY: Written only during single-owner setup while `TRAP_READY` / `OLD_ACT_VALID`
// are `false`, published via `Ordering::Release`, and read via `Ordering::Acquire`
// inside the `SIGSYS` signal handler.
unsafe impl<T> Sync for SignalStatic<T> {}

static TRAP_READY: AtomicBool = AtomicBool::new(false);
static TRAP_IN_HANDLER: AtomicBool = AtomicBool::new(false);
static TRAP_PROFILE: AtomicI32 = AtomicI32::new(0);
static TRAP_FLAGS: AtomicU32 = AtomicU32::new(0);
static TRAP_PATH: SignalStatic<[u8; TRAP_PATH_BUF_LEN]> =
    SignalStatic(UnsafeCell::new([0u8; TRAP_PATH_BUF_LEN]));

static OLD_ACT_VALID: AtomicBool = AtomicBool::new(false);
static OLD_ACT: SignalStatic<core::mem::MaybeUninit<libc::sigaction>> =
    SignalStatic(UnsafeCell::new(core::mem::MaybeUninit::uninit()));

/// Linux/Android kernel `siginfo_t` prefix for `_sigsys` (`asm-generic/siginfo.h`).
///
/// Natural C alignment inserts 4 bytes of padding after `si_code` on LP64 targets
/// (`aarch64`, `x86_64`) and 0 bytes on ILP32 targets (`arm`), matching the kernel ABI.
#[repr(C)]
struct LinuxSigsysInfo {
    si_signo: libc::c_int,
    si_errno: libc::c_int,
    si_code: libc::c_int,
    call_addr: *const libc::c_void,
    syscall: libc::c_int,
    arch: libc::c_uint,
}

/// Fixed-capacity stack byte buffer with zero heap allocation, zero panics, and zero `std::fmt`.
struct StackBuf<'a> {
    buf: &'a mut [u8],
    len: usize,
}

impl<'a> StackBuf<'a> {
    fn new(buf: &'a mut [u8]) -> Self {
        Self { buf, len: 0 }
    }

    fn push_byte(&mut self, b: u8) {
        if let Some(slot) = self.buf.get_mut(self.len) {
            *slot = b;
            self.len += 1;
        }
    }

    fn push_bytes(&mut self, bytes: &[u8]) {
        for &b in bytes {
            self.push_byte(b);
        }
    }

    fn push_str(&mut self, s: &str) {
        self.push_bytes(s.as_bytes());
    }

    fn push_i32_dec(&mut self, value: i32) {
        if value < 0 {
            self.push_byte(b'-');
        }
        self.push_u64_dec(u64::from(value.unsigned_abs()));
    }

    fn push_u64_dec(&mut self, mut value: u64) {
        if value == 0 {
            self.push_byte(b'0');
            return;
        }
        let mut digits = [0u8; 20];
        let mut n = 0usize;
        while value > 0 {
            if let Some(slot) = digits.get_mut(n) {
                *slot = b'0' + (value % 10) as u8;
                value /= 10;
                n += 1;
            } else {
                break;
            }
        }
        while n > 0 {
            n -= 1;
            if let Some(&d) = digits.get(n) {
                self.push_byte(d);
            }
        }
    }

    fn push_u64_hex(&mut self, mut value: u64) {
        const HEX: &[u8; 16] = b"0123456789abcdef";
        self.push_bytes(b"0x");
        if value == 0 {
            self.push_byte(b'0');
            return;
        }
        let mut digits = [0u8; 16];
        let mut n = 0usize;
        while value > 0 {
            let nibble = (value & 0xf) as usize;
            if let (Some(slot), Some(&ch)) = (digits.get_mut(n), HEX.get(nibble)) {
                *slot = ch;
                value >>= 4;
                n += 1;
            } else {
                break;
            }
        }
        while n > 0 {
            n -= 1;
            if let Some(&d) = digits.get(n) {
                self.push_byte(d);
            }
        }
    }
}

/// Format a compact, PII-free `SIGSYS` forensic record into `out` without allocating.
///
/// Returns the number of bytes written into `out`.
#[allow(clippy::too_many_arguments)]
#[must_use]
pub fn format_trap_record(
    arch: &str,
    syscall: i32,
    si_arch: u32,
    arg0: u64,
    arg1: u64,
    pc: u64,
    profile: i32,
    flags: u32,
    out: &mut [u8; RECORD_BUF_LEN],
) -> usize {
    let mut sb = StackBuf::new(out);
    sb.push_str("arch=");
    sb.push_str(arch);
    sb.push_str(" syscall=");
    sb.push_i32_dec(syscall);
    sb.push_str(" si_arch=");
    sb.push_u64_hex(u64::from(si_arch));
    sb.push_str(" arg0=");
    sb.push_u64_hex(arg0);
    sb.push_str(" arg1=");
    sb.push_u64_hex(arg1);
    sb.push_str(" pc=");
    sb.push_u64_hex(pc);
    sb.push_str(" profile=");
    sb.push_i32_dec(profile);
    sb.push_str(" flags=");
    sb.push_u64_hex(u64::from(flags));
    sb.push_byte(b'\n');
    sb.len
}

/// Configure the static trap record path/metadata and register the async-signal-safe
/// `SIGSYS` forensic handler (`SA_SIGINFO | SA_RESETHAND | SA_ONSTACK`).
///
/// Must be called **before** installing the seccomp-BPF filter. Returns `true` if
/// the handler was registered cleanly, `false` if `trap_path` was invalid or
/// `sigaction(SIGSYS, ...)` failed.
pub fn install_sigsys_forensic_handler(trap_path: &str, profile_id: i32, flags_bits: u32) -> bool {
    let bytes = trap_path.as_bytes();
    if bytes.is_empty() || bytes.len() > MAX_TRAP_PATH_LEN || bytes.contains(&0) {
        return false;
    }

    TRAP_READY.store(false, Ordering::Release);
    TRAP_IN_HANDLER.store(false, Ordering::Release);

    // SAFETY: `TRAP_READY` is `false` and seccomp has not yet been installed; we copy
    // the validated path bytes plus NUL terminator into the fixed static buffer.
    unsafe {
        let dst = &mut *TRAP_PATH.0.get();
        dst.fill(0);
        if let Some(prefix) = dst.get_mut(..bytes.len()) {
            prefix.copy_from_slice(bytes);
        }
        if let Some(nul) = dst.get_mut(bytes.len()) {
            *nul = 0;
        }
    }

    TRAP_PROFILE.store(profile_id, Ordering::Relaxed);
    TRAP_FLAGS.store(flags_bits, Ordering::Relaxed);
    TRAP_READY.store(true, Ordering::Release);

    let handler_addr = sigsys_handler as *const () as libc::sighandler_t;

    // SAFETY: `new_act` and `prev_act` are properly initialized `libc::sigaction` structs;
    // `sigaction(SIGSYS, ...)` installs our async-signal-safe handler with `SA_SIGINFO |
    // SA_RESETHAND | SA_ONSTACK` and returns any prior handler (e.g. Android `debuggerd`).
    unsafe {
        let mut new_act: libc::sigaction = core::mem::zeroed();
        new_act.sa_sigaction = handler_addr;
        new_act.sa_flags = libc::SA_SIGINFO | libc::SA_RESETHAND | libc::SA_ONSTACK;
        let _ = libc::sigemptyset(core::ptr::addr_of_mut!(new_act.sa_mask));

        let mut prev_act: libc::sigaction = core::mem::zeroed();
        if libc::sigaction(
            libc::SIGSYS,
            core::ptr::addr_of!(new_act),
            core::ptr::addr_of_mut!(prev_act),
        ) != 0
        {
            TRAP_READY.store(false, Ordering::Release);
            return false;
        }

        // Never overwrite `OLD_ACT` with our own handler if installed more than once.
        if prev_act.sa_sigaction != handler_addr {
            OLD_ACT_VALID.store(false, Ordering::Release);
            let _ = (*OLD_ACT.0.get()).write(prev_act);
            OLD_ACT_VALID.store(true, Ordering::Release);
        }
    }

    true
}

/// Extract `(arg0, arg1, pc)` from Linux/Android `ucontext_t` for the current ABI.
///
/// # Safety
/// `ucontext` must either be null or point to a kernel-provided `libc::ucontext_t`.
unsafe fn extract_ucontext_regs(ucontext: *const libc::c_void) -> (u64, u64, u64) {
    if ucontext.is_null() {
        return (0, 0, 0);
    }

    // SAFETY: Caller guarantees `ucontext` is a valid kernel-provided `libc::ucontext_t`.
    unsafe {
        #[cfg(target_arch = "aarch64")]
        {
            let uc = &*(ucontext.cast::<libc::ucontext_t>());
            let r0 = uc.uc_mcontext.regs.first().copied().unwrap_or(0);
            let r1 = uc.uc_mcontext.regs.get(1).copied().unwrap_or(0);
            (r0, r1, uc.uc_mcontext.pc)
        }

        #[cfg(target_arch = "arm")]
        {
            let uc = &*(ucontext.cast::<libc::ucontext_t>());
            (
                u64::from(uc.uc_mcontext.arm_r0),
                u64::from(uc.uc_mcontext.arm_r1),
                u64::from(uc.uc_mcontext.arm_pc),
            )
        }

        #[cfg(target_arch = "x86_64")]
        {
            let uc = &*(ucontext.cast::<libc::ucontext_t>());
            let gregs = &uc.uc_mcontext.gregs;
            let rdi = gregs.get(libc::REG_RDI as usize).copied().unwrap_or(0) as u64;
            let rsi = gregs.get(libc::REG_RSI as usize).copied().unwrap_or(0) as u64;
            let rip = gregs.get(libc::REG_RIP as usize).copied().unwrap_or(0) as u64;
            (rdi, rsi, rip)
        }

        #[cfg(not(any(target_arch = "aarch64", target_arch = "arm", target_arch = "x86_64")))]
        {
            let _ = ucontext;
            (0, 0, 0)
        }
    }
}

/// Write `data` to the pre-configured static `TRAP_PATH` using strictly async-signal-safe
/// allowed syscalls (`openat`, `write`, `close`).
///
/// # Safety
/// Caller must ensure `TRAP_READY` was observed `true` with `Ordering::Acquire`.
unsafe fn write_trap_file_async_safe(data: &[u8]) {
    let flags = libc::O_WRONLY | libc::O_CREAT | libc::O_TRUNC | libc::O_CLOEXEC | libc::O_NOFOLLOW;
    let mode: libc::c_uint = 0o600;
    // SAFETY: `TRAP_READY` Acquire fence guarantees `TRAP_PATH` holds a NUL-terminated path;
    // `openat`, `write`, and `close` are POSIX async-signal-safe and in the seccomp allowlist.
    unsafe {
        let path_ptr = (*TRAP_PATH.0.get()).as_ptr().cast::<libc::c_char>();
        let fd = libc::openat(libc::AT_FDCWD, path_ptr, flags, mode);
        if fd < 0 {
            return;
        }

        let mut offset = 0usize;
        let mut attempts = 0usize;
        while offset < data.len() && attempts < 8 {
            attempts += 1;
            let n = libc::write(
                fd,
                data.as_ptr().add(offset).cast::<libc::c_void>(),
                data.len() - offset,
            );
            if n > 0 {
                offset = offset.saturating_add(n as usize);
            } else {
                break;
            }
        }
        let _ = libc::close(fd);
    }
}

/// Invoke the previously registered `SIGSYS` handler (e.g. Android `debuggerd_signal_handler`)
/// with the original kernel `siginfo_t` and `ucontext_t`, preserving tombstones and
/// `ApplicationExitInfo` native crash traces.
///
/// # Safety
/// Must only be called from `sigsys_handler` with the kernel-delivered signal arguments.
unsafe fn chain_previous_handler(
    signum: libc::c_int,
    info: *mut libc::siginfo_t,
    ucontext: *mut libc::c_void,
) {
    if !OLD_ACT_VALID.load(Ordering::Acquire) {
        return;
    }
    // SAFETY: `OLD_ACT_VALID` Acquire fence guarantees `OLD_ACT` was initialized with the
    // kernel-returned `libc::sigaction` prior to seccomp filter installation.
    unsafe {
        let prev = (*OLD_ACT.0.get()).assume_init();
        let addr = prev.sa_sigaction;
        let self_addr = sigsys_handler as *const () as libc::sighandler_t;
        if addr == libc::SIG_DFL || addr == libc::SIG_IGN || addr == self_addr {
            return;
        }
        if (prev.sa_flags & libc::SA_SIGINFO) != 0 {
            let prev_fn: extern "C" fn(libc::c_int, *mut libc::siginfo_t, *mut libc::c_void) =
                core::mem::transmute(addr);
            prev_fn(signum, info, ucontext);
        } else {
            let prev_fn: extern "C" fn(libc::c_int) = core::mem::transmute(addr);
            prev_fn(signum);
        }
    }
}

/// Unconditionally terminate the process with `SIGSYS` (`SIG_DFL`), ensuring a blocked
/// syscall can never resume execution even if a chained handler returns.
///
/// # Safety
/// Async-signal-safe termination sequence using `sigaction`, `sigprocmask`, `raise`, `_exit`.
unsafe fn terminate_with_sigsys() -> ! {
    // SAFETY: All calls here (`sigaction`, `sigprocmask`, `raise`, `_exit`) are async-signal-safe
    // and unconditionally allowed by the `App` seccomp-BPF allowlist.
    unsafe {
        let mut dfl: libc::sigaction = core::mem::zeroed();
        dfl.sa_sigaction = libc::SIG_DFL;
        let _ = libc::sigemptyset(core::ptr::addr_of_mut!(dfl.sa_mask));
        let _ = libc::sigaction(libc::SIGSYS, core::ptr::addr_of!(dfl), core::ptr::null_mut());

        let mut unblock: libc::sigset_t = core::mem::zeroed();
        let _ = libc::sigemptyset(core::ptr::addr_of_mut!(unblock));
        let _ = libc::sigaddset(core::ptr::addr_of_mut!(unblock), libc::SIGSYS);
        let _ = libc::sigprocmask(
            libc::SIG_UNBLOCK,
            core::ptr::addr_of!(unblock),
            core::ptr::null_mut(),
        );

        let _ = libc::raise(libc::SIGSYS);
        libc::_exit(128 + libc::SIGSYS);
    }
}

extern "C" fn sigsys_handler(
    signum: libc::c_int,
    info: *mut libc::siginfo_t,
    ucontext: *mut libc::c_void,
) {
    // SAFETY: Strictly async-signal-safe path: fixed stack buffer, atomics, raw allowed
    // syscalls (`openat`/`write`/`close`), optional chain to saved prior handler, then
    // guaranteed `SIG_DFL` `SIGSYS` process termination.
    unsafe {
        if !TRAP_IN_HANDLER.swap(true, Ordering::AcqRel) {
            if TRAP_READY.load(Ordering::Acquire) {
                let (syscall_nr, si_arch, call_addr) = if info.is_null() {
                    (-1, 0, 0u64)
                } else {
                    let s = &*(info.cast::<LinuxSigsysInfo>());
                    (s.syscall, s.arch, s.call_addr as usize as u64)
                };
                let (arg0, arg1, uc_pc) = extract_ucontext_regs(ucontext);
                let pc = if call_addr != 0 { call_addr } else { uc_pc };
                let arch = SeccompArch::current_target().map_or("unknown", SeccompArch::name);
                let profile = TRAP_PROFILE.load(Ordering::Relaxed);
                let flags = TRAP_FLAGS.load(Ordering::Relaxed);

                let mut record = [0u8; RECORD_BUF_LEN];
                let len = format_trap_record(
                    arch,
                    syscall_nr,
                    si_arch,
                    arg0,
                    arg1,
                    pc,
                    profile,
                    flags,
                    &mut record,
                );
                if let Some(slice) = record.get(..len) {
                    write_trap_file_async_safe(slice);
                }
            }

            chain_previous_handler(signum, info, ucontext);
        }

        terminate_with_sigsys();
    }
}

#[cfg(test)]
mod tests {
    use super::{format_trap_record, RECORD_BUF_LEN};

    #[test]
    fn format_trap_record_emits_compact_pii_free_fields() -> Result<(), String> {
        let mut buf = [0u8; RECORD_BUF_LEN];
        let n = format_trap_record(
            "x86_64",
            41,
            0xc000_003e,
            0x11,
            0x3,
            0x0000_7f12_3456_7890,
            0,
            0x1,
            &mut buf,
        );
        let slice = buf.get(..n).ok_or("record length out of bounds")?;
        let text = core::str::from_utf8(slice).map_err(|e| e.to_string())?;
        assert_eq!(
            text,
            "arch=x86_64 syscall=41 si_arch=0xc000003e arg0=0x11 arg1=0x3 pc=0x7f1234567890 profile=0 flags=0x1\n"
        );
        Ok(())
    }

    #[test]
    fn format_trap_record_handles_zero_and_negative_values() -> Result<(), String> {
        let mut buf = [0u8; RECORD_BUF_LEN];
        let n = format_trap_record("aarch64", -1, 0, 0, 0, 0, 0, 0, &mut buf);
        let slice = buf.get(..n).ok_or("record length out of bounds")?;
        let text = core::str::from_utf8(slice).map_err(|e| e.to_string())?;
        assert_eq!(
            text,
            "arch=aarch64 syscall=-1 si_arch=0x0 arg0=0x0 arg1=0x0 pc=0x0 profile=0 flags=0x0\n"
        );
        Ok(())
    }
}
