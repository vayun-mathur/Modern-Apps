#![forbid(unsafe_code)]
//! Explicit `aarch64` (`AUDIT_ARCH_AARCH64`) Linux syscall allowlist tables.
//!
//! Numbers verified against Android NDK 29 `<asm-generic/unistd.h>` for
//! `aarch64-linux-android` and audited against AOSP bionic's app baseline,
//! with high-risk and unused kernel attack-surface syscalls explicitly excluded.

/// `ioctl(2)` on `aarch64`.
pub const NR_IOCTL: u32 = 29;
/// `prctl(2)` on `aarch64`.
pub const NR_PRCTL: u32 = 167;
/// `socket(2)` on `aarch64`.
pub const NR_SOCKET: u32 = 198;
/// `socketpair(2)` on `aarch64`.
pub const NR_SOCKETPAIR: u32 = 199;
/// `sendto(2)` on `aarch64`.
pub const NR_SENDTO: u32 = 206;
/// `recvfrom(2)` on `aarch64`.
pub const NR_RECVFROM: u32 = 207;
/// `clone(2)` on `aarch64`.
pub const NR_CLONE: u32 = 220;
/// `mmap(2)` on `aarch64`.
pub const NR_MMAP: u32 = 222;
/// `mprotect(2)` on `aarch64`.
pub const NR_MPROTECT: u32 = 226;

/// Unconditional allowed syscalls for Android apps on `aarch64` (strictly sorted).
///
/// Conditional syscalls (`prctl` = 167, `socket` = 198, `socketpair` = 199, `sendto` = 206,
/// `recvfrom` = 207, `clone` = 220) and capability-gated tables (`APP_NET_SOCKETS`,
/// `APP_MLOCK`) are omitted here and enforced by the compiler. High-risk and unused
/// syscalls (`bpf`, `perf_event_open`, `unshare`, `setns`, `pivot_root`, `quotactl`,
/// `personality`, `ptrace`, `process_vm_writev`, `pidfd_*`, `landlock_*`, `sync`/`syncfs`,
/// `setpgid`, `sched_setparam`/`sched_setattr`, `io_*`, `io_uring_*`, `vmsplice`, `tee`,
/// `mknodat`, `fchownat`, `*xattrat`, `mlock2`, `mlockall`, `munlockall`, `ioprio_*`,
/// `execveat`, `clone3`, `keyctl`, `add_key`, `request_key`, `mount`, `umount2`, `swapon`,
/// `swapoff`, `reboot`, `*module`, `kexec_load`, `acct`, `set*uid*`, `set*gid*`,
/// `setgroups`, `chroot`, `syslog`, `settimeofday`, `clock_settime`, `adjtimex`,
/// `clock_adjtime`, `sethostname`, `setdomainname`) are hard-denied. Verified cold-path
/// probes (`APP_SOFT_DENY_ENOSYS`) return `ENOSYS` without executing kernel handlers.
pub const APP_UNCONDITIONAL: &[u32] = &[
    17,  // getcwd
    19,  // eventfd2
    20,  // epoll_create1
    21,  // epoll_ctl
    22,  // epoll_pwait
    23,  // dup
    24,  // dup3
    25,  // fcntl
    26,  // inotify_init1
    27,  // inotify_add_watch
    28,  // inotify_rm_watch
    29,  // ioctl
    32,  // flock
    34,  // mkdirat
    35,  // unlinkat
    36,  // symlinkat (libc++_shared.so std::filesystem + JGit)
    37,  // linkat (libc++_shared.so std::filesystem)
    38,  // renameat
    43,  // statfs
    44,  // fstatfs
    45,  // truncate
    46,  // ftruncate
    47,  // fallocate
    48,  // faccessat
    49,  // chdir
    50,  // fchdir
    52,  // fchmod
    53,  // fchmodat
    56,  // openat
    57,  // close
    59,  // pipe2
    61,  // getdents64
    62,  // lseek
    63,  // read
    64,  // write
    65,  // readv
    66,  // writev
    67,  // pread64
    68,  // pwrite64
    69,  // preadv
    70,  // pwritev
    72,  // pselect6
    73,  // ppoll
    74,  // signalfd4
    78,  // readlinkat
    79,  // newfstatat
    80,  // fstat
    82,  // fsync
    83,  // fdatasync
    84,  // sync_file_range
    85,  // timerfd_create
    86,  // timerfd_settime
    87,  // timerfd_gettime
    88,  // utimensat
    90,  // capget
    93,  // exit
    94,  // exit_group
    95,  // waitid
    96,  // set_tid_address
    98,  // futex
    101, // nanosleep
    102, // getitimer
    103, // setitimer
    107, // timer_create
    108, // timer_gettime
    109, // timer_getoverrun
    110, // timer_settime
    111, // timer_delete
    113, // clock_gettime
    114, // clock_getres
    115, // clock_nanosleep
    120, // sched_getscheduler
    121, // sched_getparam
    122, // sched_setaffinity
    123, // sched_getaffinity
    124, // sched_yield
    125, // sched_get_priority_max
    126, // sched_get_priority_min
    127, // sched_rr_get_interval
    128, // restart_syscall
    129, // kill
    130, // tkill
    131, // tgkill
    132, // sigaltstack
    133, // rt_sigsuspend
    134, // rt_sigaction
    135, // rt_sigprocmask
    136, // rt_sigpending
    137, // rt_sigtimedwait
    138, // rt_sigqueueinfo
    139, // rt_sigreturn
    140, // setpriority
    141, // getpriority
    148, // getresuid
    150, // getresgid
    153, // times
    155, // getpgid
    156, // getsid
    158, // getgroups
    160, // uname
    163, // getrlimit
    164, // setrlimit
    165, // getrusage
    166, // umask
    168, // getcpu
    169, // gettimeofday
    172, // getpid
    173, // getppid
    174, // getuid
    175, // geteuid
    176, // getgid
    177, // getegid
    178, // gettid
    179, // sysinfo
    203, // connect
    204, // getsockname
    205, // getpeername
    208, // setsockopt
    209, // getsockopt
    210, // shutdown
    211, // sendmsg
    212, // recvmsg
    213, // readahead
    214, // brk
    215, // munmap
    216, // mremap
    221, // execve (required by debuggerd / crash_dump64)
    222, // mmap
    223, // fadvise64
    226, // mprotect
    227, // msync
    233, // madvise
    240, // rt_tgsigqueueinfo
    260, // wait4
    261, // prlimit64
    275, // sched_getattr
    276, // renameat2
    277, // seccomp (strictly monotonic further tightening only)
    278, // getrandom
    279, // memfd_create
    283, // membarrier
    286, // preadv2
    287, // pwritev2
    291, // statx
    436, // close_range
    437, // openat2
    439, // faccessat2
    440, // process_madvise
    441, // epoll_pwait2
    452, // fchmodat2
    462, // mseal
];

/// Server/batch socket syscalls on `aarch64` permitted only when `ALLOW_NET` or
/// `ALLOW_BLUETOOTH` is set (strictly sorted).
pub const APP_NET_SOCKETS: &[u32] = &[
    200, // bind
    201, // listen
    242, // accept4
    243, // recvmmsg
    269, // sendmmsg
];

/// Memory-locking syscalls on `aarch64` permitted only when `ALLOW_MLOCK` is set
/// (auto-merged by `:library:room` for `SQLCipher` key pinning; strictly sorted).
pub const APP_MLOCK: &[u32] = &[
    228, // mlock
    229, // munlock
];

/// Cold-path probe/fallback syscalls soft-denied with `SECCOMP_RET_ERRNO(ENOSYS)`
/// in the `App` profile on `aarch64` (strictly sorted).
///
/// The Linux kernel never executes any of these syscall handlers; every caller
/// (`SQLCipher` `robust_fchown`, Conscrypt libunwind `process_vm_readv`, Android
/// `ContextImpl`/`StorageManager` xattrs, `FileUtils.copy` `splice`/`sendfile`/
/// `copy_file_range`, ART GC `mincore`/`userfaultfd`, `libringrtc_rffi`
/// `pthread_setschedparam` -> `sched_setscheduler`, `debuggerd` `capset`/`setsid`)
/// handles `ENOSYS` cleanly without `SIGSYS`.
pub const APP_SOFT_DENY_ENOSYS: &[u32] = &[
    5,   // setxattr
    6,   // lsetxattr
    7,   // fsetxattr
    8,   // getxattr
    9,   // lgetxattr
    10,  // fgetxattr
    11,  // listxattr
    12,  // llistxattr
    13,  // flistxattr
    14,  // removexattr
    15,  // lremovexattr
    16,  // fremovexattr
    55,  // fchown
    71,  // sendfile
    76,  // splice
    91,  // capset
    119, // sched_setscheduler
    157, // setsid
    232, // mincore
    270, // process_vm_readv
    282, // userfaultfd
    285, // copy_file_range
];

/// Unconditional allowed syscalls for `IsolatedWorker` on `aarch64` (strictly sorted).
///
/// No `socket`, no `openat`, no `execve`, no `clone`, no `prctl`. Conditional syscalls
/// (`ioctl` = Binder only, `mmap`/`mprotect` = no `PROT_EXEC`) are handled separately.
pub const ISOLATED_WORKER_UNCONDITIONAL: &[u32] = &[
    21,  // epoll_ctl
    22,  // epoll_pwait
    25,  // fcntl
    57,  // close
    62,  // lseek
    63,  // read
    64,  // write
    65,  // readv
    66,  // writev
    67,  // pread64
    68,  // pwrite64
    73,  // ppoll
    80,  // fstat
    93,  // exit
    94,  // exit_group
    98,  // futex
    101, // nanosleep
    113, // clock_gettime
    114, // clock_getres
    115, // clock_nanosleep
    124, // sched_yield
    128, // restart_syscall
    131, // tgkill
    134, // rt_sigaction
    135, // rt_sigprocmask
    139, // rt_sigreturn
    169, // gettimeofday
    172, // getpid
    178, // gettid
    214, // brk
    215, // munmap
    233, // madvise
    278, // getrandom
];
