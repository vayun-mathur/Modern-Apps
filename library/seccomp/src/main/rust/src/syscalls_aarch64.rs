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
/// Conditional syscalls (`ioctl` = 29, `prctl` = 167, `socket` = 198, `socketpair` = 199,
/// `sendto` = 206, `recvfrom` = 207, `clone` = 220) and capability-gated tables
/// (`APP_NET_SOCKETS`) are omitted here and enforced by the compiler. Exploit-only,
/// privilege-escalation, and container-escape syscalls (`APP_HARD_DENY`) hard-deny with
/// `TRAP`/`KILL_PROCESS`; every other unlisted syscall returns `SECCOMP_RET_ERRNO(ENOSYS)`
/// without executing any Linux kernel syscall handler.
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
    202, // accept
    242, // accept4
    243, // recvmmsg
    269, // sendmmsg
];

/// Exploit-only, privilege-escalation, and container-escape syscalls hard-denied
/// (`SECCOMP_RET_TRAP` / `SECCOMP_RET_KILL_PROCESS`) in the `App` profile on `aarch64`
/// (strictly sorted).
///
/// Every other unlisted syscall (including OEM HAL/GPU probes and future Linux 6.15+
/// syscalls) returns `SECCOMP_RET_ERRNO(ENOSYS)` without executing any kernel handler.
pub const APP_HARD_DENY: &[u32] = &[
    33,  // mknodat
    39,  // umount2
    40,  // mount
    41,  // pivot_root
    51,  // chroot
    60,  // quotactl
    89,  // acct
    92,  // personality
    97,  // unshare
    104, // kexec_load
    105, // init_module
    106, // delete_module
    112, // clock_settime
    116, // syslog
    117, // ptrace
    142, // reboot
    143, // setregid
    144, // setgid
    145, // setreuid
    146, // setuid
    147, // setresuid
    149, // setresgid
    151, // setfsuid
    152, // setfsgid
    159, // setgroups
    161, // sethostname
    162, // setdomainname
    170, // settimeofday
    171, // adjtimex
    217, // add_key
    218, // request_key
    219, // keyctl
    224, // swapon
    225, // swapoff
    241, // perf_event_open
    266, // clock_adjtime
    268, // setns
    271, // process_vm_writev
    273, // finit_module
    280, // bpf
    281, // execveat
    294, // kexec_file_load
    425, // io_uring_setup
    426, // io_uring_enter
    427, // io_uring_register
    428, // open_tree
    429, // move_mount
    430, // fsopen
    431, // fsconfig
    432, // fsmount
    433, // fspick
    442, // mount_setattr
    443, // quotactl_fd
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
