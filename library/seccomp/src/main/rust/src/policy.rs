#![forbid(unsafe_code)]
//! Seccomp policy definitions: target architectures, per-app capability flags,
//! profiles (`App` and `IsolatedWorker`), socket domain allowlists, and argument masks.

use crate::bpf::{
    AUDIT_ARCH_AARCH64, AUDIT_ARCH_ARM, AUDIT_ARCH_X86_64, SECCOMP_RET_KILL_PROCESS,
    SECCOMP_RET_TRAP,
};
use crate::{syscalls_aarch64, syscalls_arm, syscalls_x86_64};

// ---- Linux socket address families (<sys/socket.h>) ----

/// Local Unix domain sockets (`AF_UNIX` / `AF_LOCAL`).
pub const AF_UNIX: u32 = 1;
/// IPv4 Internet protocols (`AF_INET`).
pub const AF_INET: u32 = 2;
/// IPv6 Internet protocols (`AF_INET6`).
pub const AF_INET6: u32 = 10;
/// Kernel/userspace netlink sockets (`AF_NETLINK`).
pub const AF_NETLINK: u32 = 16;
/// Bluetooth sockets (`AF_BLUETOOTH`).
pub const AF_BLUETOOTH: u32 = 31;

// ---- Linux `clone(2)` namespace creation flags (<linux/sched.h>) ----

/// `CLONE_NEWTIME`: new time namespace.
pub const CLONE_NEWTIME: u32 = 0x0000_0080;
/// `CLONE_NEWNS`: new mount namespace.
pub const CLONE_NEWNS: u32 = 0x0002_0000;
/// `CLONE_NEWCGROUP`: new cgroup namespace.
pub const CLONE_NEWCGROUP: u32 = 0x0200_0000;
/// `CLONE_NEWUTS`: new UTS namespace.
pub const CLONE_NEWUTS: u32 = 0x0400_0000;
/// `CLONE_NEWIPC`: new IPC namespace.
pub const CLONE_NEWIPC: u32 = 0x0800_0000;
/// `CLONE_NEWUSER`: new user namespace.
pub const CLONE_NEWUSER: u32 = 0x1000_0000;
/// `CLONE_NEWPID`: new PID namespace.
pub const CLONE_NEWPID: u32 = 0x2000_0000;
/// `CLONE_NEWNET`: new network namespace.
pub const CLONE_NEWNET: u32 = 0x4000_0000;

/// Bitwise union of all Linux `CLONE_NEW*` namespace creation flags.
pub const CLONE_NAMESPACE_MASK: u32 = CLONE_NEWTIME
    | CLONE_NEWNS
    | CLONE_NEWCGROUP
    | CLONE_NEWUTS
    | CLONE_NEWIPC
    | CLONE_NEWUSER
    | CLONE_NEWPID
    | CLONE_NEWNET;

// ---- IsolatedWorker argument restriction constants ----

/// `PROT_EXEC` memory protection bit (`<sys/mman.h>`).
pub const PROT_EXEC: u32 = 0x0000_0004;

pub use crate::ioctl::{IOCTL_BINDER_TYPE_SHIFTED, IOCTL_TYPE_MASK};

// ---- Linux `prctl(2)` allowed opcodes for Android apps (<linux/prctl.h>) ----

/// `PR_SET_PDEATHSIG` (1): parent-death signal delivery.
pub const PR_SET_PDEATHSIG: u32 = 1;
/// `PR_GET_DUMPABLE` (3): query dumpable state (`bionic`, `debuggerd`, `GraphicsEnv`).
pub const PR_GET_DUMPABLE: u32 = 3;
/// `PR_SET_DUMPABLE` (4): toggle dumpable state (`debuggerd`, `bionic` profiling).
pub const PR_SET_DUMPABLE: u32 = 4;
/// `PR_SET_NAME` (15): set thread name (`pthread_setname_np`, ART, Media).
pub const PR_SET_NAME: u32 = 15;
/// `PR_GET_NAME` (16): read thread name (`pthread_getname_np`, `debuggerd`).
pub const PR_GET_NAME: u32 = 16;
/// `PR_GET_SECCOMP` (21): query seccomp mode.
pub const PR_GET_SECCOMP: u32 = 21;
/// `PR_SET_SECCOMP` (22): strictly monotonic seccomp filter installation.
pub const PR_SET_SECCOMP: u32 = 22;
/// `PR_SET_NO_NEW_PRIVS` (38): lock privilege gain before seccomp installation.
pub const PR_SET_NO_NEW_PRIVS: u32 = 38;
/// `PR_GET_NO_NEW_PRIVS` (39): query `no_new_privs` (`debuggerd`).
pub const PR_GET_NO_NEW_PRIVS: u32 = 39;
/// `PR_CAP_AMBIENT` (47): ambient capability query/raise (`debuggerd`).
pub const PR_CAP_AMBIENT: u32 = 47;
/// `PR_PAC_RESET_KEYS` (54): ARMv8.3 Pointer Authentication key reset (`bionic` `pthread_create`).
pub const PR_PAC_RESET_KEYS: u32 = 54;
/// `PR_SET_TAGGED_ADDR_CTRL` (55): MTE/TBI tagged pointer control (`bionic`, `debuggerd`).
pub const PR_SET_TAGGED_ADDR_CTRL: u32 = 55;
/// `PR_GET_TAGGED_ADDR_CTRL` (56): query MTE/TBI tagged pointer control (`bionic`, `debuggerd`).
pub const PR_GET_TAGGED_ADDR_CTRL: u32 = 56;
/// `PR_SET_VMA` (`0x5356_4D41`): anonymous VMA naming (`bionic`, ART, HWUI).
pub const PR_SET_VMA: u32 = 0x5356_4D41;
/// `PR_SET_PTRACER` (`0x5961_6D61`): Yama ptrace authorization (`ART`, `debuggerd`).
pub const PR_SET_PTRACER: u32 = 0x5961_6D61;

/// Exact allowlist of `prctl(option, ...)` opcodes permitted in the `App` profile
/// (strictly sorted). Any unlisted option returns `SECCOMP_RET_ERRNO(EINVAL)`.
pub const APP_ALLOWED_PRCTL_OPS: &[u32] = &[
    PR_SET_PDEATHSIG,
    PR_GET_DUMPABLE,
    PR_SET_DUMPABLE,
    PR_SET_NAME,
    PR_GET_NAME,
    PR_GET_SECCOMP,
    PR_SET_SECCOMP,
    PR_SET_NO_NEW_PRIVS,
    PR_GET_NO_NEW_PRIVS,
    PR_CAP_AMBIENT,
    PR_PAC_RESET_KEYS,
    PR_SET_TAGGED_ADDR_CTRL,
    PR_GET_TAGGED_ADDR_CTRL,
    PR_SET_VMA,
    PR_SET_PTRACER,
];

/// Supported Linux/Android ABI architectures for seccomp-BPF generation.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum SeccompArch {
    /// 64-bit ARM (`arm64-v8a`, `AUDIT_ARCH_AARCH64`).
    Aarch64,
    /// 32-bit ARM EABI (`armeabi-v7a`, `AUDIT_ARCH_ARM`).
    Arm,
    /// 64-bit x86 (`x86_64`, `AUDIT_ARCH_X86_64`).
    X86_64,
}

impl SeccompArch {
    /// All architectures supported by Modern-Apps.
    pub const ALL: [Self; 3] = [Self::Aarch64, Self::Arm, Self::X86_64];

    /// Compile-time architecture matching the current binary's target.
    #[must_use]
    pub const fn current_target() -> Option<Self> {
        #[cfg(target_arch = "aarch64")]
        {
            Some(Self::Aarch64)
        }
        #[cfg(target_arch = "arm")]
        {
            Some(Self::Arm)
        }
        #[cfg(target_arch = "x86_64")]
        {
            Some(Self::X86_64)
        }
        #[cfg(not(any(target_arch = "aarch64", target_arch = "arm", target_arch = "x86_64")))]
        {
            None
        }
    }

    /// Short human-readable architecture name for diagnostics and logging.
    #[must_use]
    pub const fn name(self) -> &'static str {
        match self {
            Self::Aarch64 => "aarch64",
            Self::Arm => "arm",
            Self::X86_64 => "x86_64",
        }
    }

    /// Exact Linux `AUDIT_ARCH_*` constant for this architecture.
    #[must_use]
    pub const fn audit_arch(self) -> u32 {
        match self {
            Self::Aarch64 => AUDIT_ARCH_AARCH64,
            Self::Arm => AUDIT_ARCH_ARM,
            Self::X86_64 => AUDIT_ARCH_X86_64,
        }
    }

    /// Whether syscall arguments are 64-bit registers (`true` for LP64, `false` for ILP32).
    #[must_use]
    pub const fn is_64bit(self) -> bool {
        match self {
            Self::Aarch64 | Self::X86_64 => true,
            Self::Arm => false,
        }
    }

    /// `socket(2)` syscall number on this architecture.
    #[must_use]
    pub const fn socket_nr(self) -> u32 {
        match self {
            Self::Aarch64 => syscalls_aarch64::NR_SOCKET,
            Self::Arm => syscalls_arm::NR_SOCKET,
            Self::X86_64 => syscalls_x86_64::NR_SOCKET,
        }
    }

    /// `socketpair(2)` syscall number on this architecture.
    #[must_use]
    pub const fn socketpair_nr(self) -> u32 {
        match self {
            Self::Aarch64 => syscalls_aarch64::NR_SOCKETPAIR,
            Self::Arm => syscalls_arm::NR_SOCKETPAIR,
            Self::X86_64 => syscalls_x86_64::NR_SOCKETPAIR,
        }
    }

    /// `clone(2)` syscall number on this architecture.
    #[must_use]
    pub const fn clone_nr(self) -> u32 {
        match self {
            Self::Aarch64 => syscalls_aarch64::NR_CLONE,
            Self::Arm => syscalls_arm::NR_CLONE,
            Self::X86_64 => syscalls_x86_64::NR_CLONE,
        }
    }

    /// `prctl(2)` syscall number on this architecture.
    #[must_use]
    pub const fn prctl_nr(self) -> u32 {
        match self {
            Self::Aarch64 => syscalls_aarch64::NR_PRCTL,
            Self::Arm => syscalls_arm::NR_PRCTL,
            Self::X86_64 => syscalls_x86_64::NR_PRCTL,
        }
    }

    /// `sendto(2)` syscall number on this architecture.
    #[must_use]
    pub const fn sendto_nr(self) -> u32 {
        match self {
            Self::Aarch64 => syscalls_aarch64::NR_SENDTO,
            Self::Arm => syscalls_arm::NR_SENDTO,
            Self::X86_64 => syscalls_x86_64::NR_SENDTO,
        }
    }

    /// `recvfrom(2)` syscall number on this architecture.
    #[must_use]
    pub const fn recvfrom_nr(self) -> u32 {
        match self {
            Self::Aarch64 => syscalls_aarch64::NR_RECVFROM,
            Self::Arm => syscalls_arm::NR_RECVFROM,
            Self::X86_64 => syscalls_x86_64::NR_RECVFROM,
        }
    }

    /// `ioctl(2)` syscall number on this architecture.
    #[must_use]
    pub const fn ioctl_nr(self) -> u32 {
        match self {
            Self::Aarch64 => syscalls_aarch64::NR_IOCTL,
            Self::Arm => syscalls_arm::NR_IOCTL,
            Self::X86_64 => syscalls_x86_64::NR_IOCTL,
        }
    }

    /// `mmap(2)` (64-bit) or `mmap2(2)` (arm32) syscall number on this architecture.
    #[must_use]
    pub const fn mmap_nr(self) -> u32 {
        match self {
            Self::Aarch64 => syscalls_aarch64::NR_MMAP,
            Self::Arm => syscalls_arm::NR_MMAP2,
            Self::X86_64 => syscalls_x86_64::NR_MMAP,
        }
    }

    /// `mprotect(2)` syscall number on this architecture.
    #[must_use]
    pub const fn mprotect_nr(self) -> u32 {
        match self {
            Self::Aarch64 => syscalls_aarch64::NR_MPROTECT,
            Self::Arm => syscalls_arm::NR_MPROTECT,
            Self::X86_64 => syscalls_x86_64::NR_MPROTECT,
        }
    }

    /// Unconditional app allowlist (excludes argument-filtered `ioctl`, `socket`,
    /// `socketpair`, `clone`, `prctl`, `sendto`/`recvfrom`, capability-gated
    /// `APP_NET_SOCKETS`, and `APP_MLOCK`).
    #[must_use]
    pub const fn app_unconditional_syscalls(self) -> &'static [u32] {
        match self {
            Self::Aarch64 => syscalls_aarch64::APP_UNCONDITIONAL,
            Self::Arm => syscalls_arm::APP_UNCONDITIONAL,
            Self::X86_64 => syscalls_x86_64::APP_UNCONDITIONAL,
        }
    }

    /// Server/batch socket syscalls (`bind`, `listen`, `accept4`, `recvmmsg`, `sendmmsg`,
    /// plus `recvmmsg_time64` on 32-bit `arm`) permitted only when `ALLOW_NET` or
    /// `ALLOW_BLUETOOTH` is set.
    #[must_use]
    pub const fn app_net_socket_syscalls(self) -> &'static [u32] {
        match self {
            Self::Aarch64 => syscalls_aarch64::APP_NET_SOCKETS,
            Self::Arm => syscalls_arm::APP_NET_SOCKETS,
            Self::X86_64 => syscalls_x86_64::APP_NET_SOCKETS,
        }
    }

    /// Memory-locking syscalls (`mlock`, `munlock`) permitted only when `ALLOW_MLOCK`
    /// is set (merged automatically from `:library:room` for `SQLCipher` apps).
    #[must_use]
    pub const fn app_mlock_syscalls(self) -> &'static [u32] {
        match self {
            Self::Aarch64 => syscalls_aarch64::APP_MLOCK,
            Self::Arm => syscalls_arm::APP_MLOCK,
            Self::X86_64 => syscalls_x86_64::APP_MLOCK,
        }
    }

    /// Cold-path probe/fallback syscalls in the `App` profile that return
    /// `SECCOMP_RET_ERRNO(ENOSYS)` without executing the kernel handler or raising `SIGSYS`.
    #[must_use]
    pub const fn app_soft_deny_enosys_syscalls(self) -> &'static [u32] {
        match self {
            Self::Aarch64 => syscalls_aarch64::APP_SOFT_DENY_ENOSYS,
            Self::Arm => syscalls_arm::APP_SOFT_DENY_ENOSYS,
            Self::X86_64 => syscalls_x86_64::APP_SOFT_DENY_ENOSYS,
        }
    }

    /// Unconditional `IsolatedWorker` allowlist (excludes `ioctl`, `mmap`/`mmap2`,
    /// and `mprotect`, which are argument-filtered separately).
    #[must_use]
    pub const fn isolated_worker_unconditional_syscalls(self) -> &'static [u32] {
        match self {
            Self::Aarch64 => syscalls_aarch64::ISOLATED_WORKER_UNCONDITIONAL,
            Self::Arm => syscalls_arm::ISOLATED_WORKER_UNCONDITIONAL,
            Self::X86_64 => syscalls_x86_64::ISOLATED_WORKER_UNCONDITIONAL,
        }
    }
}

/// Bitmask of per-app capabilities derived from `PackageManager` requested permissions.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct PolicyFlags(u32);

impl PolicyFlags {
    /// Strictest offline app profile: `socket()` permits `AF_UNIX` only.
    pub const OFFLINE: Self = Self(0);

    /// App holds `android.permission.INTERNET`: allow `AF_INET`, `AF_INET6`, `AF_NETLINK`.
    pub const ALLOW_NET: u32 = 1 << 0;

    /// App holds Bluetooth permission: allow `AF_BLUETOOTH`.
    pub const ALLOW_BLUETOOTH: u32 = 1 << 1;

    /// Explicitly allow `AF_NETLINK` without granting `AF_INET`/`AF_INET6`.
    pub const ALLOW_NETLINK: u32 = 1 << 2;

    /// Use `SECCOMP_RET_KILL_PROCESS` instead of `SECCOMP_RET_TRAP` on syscall violations.
    ///
    /// Note: `AUDIT_ARCH` mismatches ALWAYS return `SECCOMP_RET_KILL_PROCESS` regardless.
    pub const KILL_ON_VIOLATION: u32 = 1 << 3;

    /// App bundles `:library:room` (SQLCipher): allow `mlock` and `munlock` for key pinning.
    pub const ALLOW_MLOCK: u32 = 1 << 4;

    /// App declares a `BIND_VPN_SERVICE` service: allow `TUN*` (`0x54C8..=0x54E5`) ioctls.
    pub const ALLOW_VPN: u32 = 1 << 5;

    /// App declares USB host/accessory hardware or `MANAGE_USB`: allow `USBDEVFS` (`'U'`) ioctls.
    pub const ALLOW_USB: u32 = 1 << 6;

    /// App declares `android.permission.CAMERA`: allow V4L2 `VIDIOC_*` (`'V'`) ioctls.
    pub const ALLOW_CAMERA: u32 = 1 << 7;

    /// Construct flags from a raw bitmask, masking out any unknown bits fail-closed.
    #[must_use]
    pub const fn from_bits_truncate(bits: u32) -> Self {
        let valid = Self::ALLOW_NET
            | Self::ALLOW_BLUETOOTH
            | Self::ALLOW_NETLINK
            | Self::KILL_ON_VIOLATION
            | Self::ALLOW_MLOCK
            | Self::ALLOW_VPN
            | Self::ALLOW_USB
            | Self::ALLOW_CAMERA;
        Self(bits & valid)
    }

    /// Raw bit representation.
    #[must_use]
    pub const fn bits(self) -> u32 {
        self.0
    }

    /// Whether `AF_INET` and `AF_INET6` sockets are permitted.
    #[must_use]
    pub const fn allows_net(self) -> bool {
        (self.0 & Self::ALLOW_NET) != 0
    }

    /// Whether `AF_BLUETOOTH` sockets are permitted.
    #[must_use]
    pub const fn allows_bluetooth(self) -> bool {
        (self.0 & Self::ALLOW_BLUETOOTH) != 0
    }

    /// Whether server/datagram socket syscalls (`bind`, `listen`, `accept4`, `recvmmsg`,
    /// `sendmmsg`, and addressed `sendto`/`recvfrom`) are permitted.
    #[must_use]
    pub const fn allows_network_sockets(self) -> bool {
        self.allows_net() || self.allows_bluetooth()
    }

    /// Whether `AF_NETLINK` sockets are permitted.
    #[must_use]
    pub const fn allows_netlink(self) -> bool {
        (self.0 & (Self::ALLOW_NET | Self::ALLOW_NETLINK)) != 0
    }

    /// Whether `mlock(2)` and `munlock(2)` are permitted (`SQLCipher` key pinning).
    #[must_use]
    pub const fn allows_mlock(self) -> bool {
        (self.0 & Self::ALLOW_MLOCK) != 0
    }

    /// Whether `TUN*` (`0x54C8..=0x54E5`) ioctls are permitted.
    #[must_use]
    pub const fn allows_vpn(self) -> bool {
        (self.0 & Self::ALLOW_VPN) != 0
    }

    /// Whether `USBDEVFS` (`'U'`, `0x55`) ioctls are permitted.
    #[must_use]
    pub const fn allows_usb(self) -> bool {
        (self.0 & Self::ALLOW_USB) != 0
    }

    /// Whether V4L2 `VIDIOC_*` (`'V'`, `0x56`) ioctls are permitted.
    #[must_use]
    pub const fn allows_camera(self) -> bool {
        (self.0 & Self::ALLOW_CAMERA) != 0
    }

    /// Action returned when a syscall or argument violates the allowlist.
    #[must_use]
    pub const fn deny_action(self) -> DenyAction {
        if (self.0 & Self::KILL_ON_VIOLATION) != 0 {
            DenyAction::KillProcess
        } else {
            DenyAction::Trap
        }
    }

    /// Exact list of permitted `socket(domain, ...)` families for these flags.
    #[must_use]
    pub fn allowed_socket_domains(self) -> Vec<u32> {
        let mut domains = Vec::with_capacity(5);
        domains.push(AF_UNIX);
        if self.allows_net() {
            domains.push(AF_INET);
            domains.push(AF_INET6);
        }
        if self.allows_netlink() {
            domains.push(AF_NETLINK);
        }
        if self.allows_bluetooth() {
            domains.push(AF_BLUETOOTH);
        }
        domains
    }
}

/// Terminal seccomp action emitted for disallowed syscalls.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum DenyAction {
    /// `SECCOMP_RET_TRAP`: delivers synchronous `SIGSYS` with exact `si_syscall`
    /// (matching Android Zygote's policy; kills process immediately and logs to tombstone).
    Trap,
    /// `SECCOMP_RET_KILL_PROCESS`: uncatchable immediate process termination.
    KillProcess,
}

impl DenyAction {
    /// Kernel `SECCOMP_RET_*` constant for this deny action.
    #[must_use]
    pub const fn seccomp_ret(self) -> u32 {
        match self {
            Self::Trap => SECCOMP_RET_TRAP,
            Self::KillProcess => SECCOMP_RET_KILL_PROCESS,
        }
    }
}

/// High-level seccomp profile to compile and install.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum SeccompProfile {
    /// Standard Modern-Apps Android application profile with capability-scoped `socket()`
    /// and namespace-blocked `clone()`.
    App(PolicyFlags),
    /// Ultra-tight ~35-syscall profile for `isolatedProcess` workers: no `socket`,
    /// no `openat`, no `execve`, no `clone`, Binder-only `ioctl`, W^X `mmap`/`mprotect`.
    IsolatedWorker(DenyAction),
}

impl SeccompProfile {
    /// Deny action used for disallowed syscalls in this profile.
    #[must_use]
    pub const fn deny_action(self) -> DenyAction {
        match self {
            Self::App(flags) => flags.deny_action(),
            Self::IsolatedWorker(action) => action,
        }
    }
}
