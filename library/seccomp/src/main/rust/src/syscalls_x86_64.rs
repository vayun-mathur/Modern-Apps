#![forbid(unsafe_code)]
//! Explicit `x86_64` (`AUDIT_ARCH_X86_64`) Linux syscall allowlist tables.
//!
//! Numbers verified against Android NDK 29 `<asm/unistd_64.h>` for
//! `x86_64-linux-android` and audited against AOSP bionic's app baseline,
//! with high-risk kernel attack-surface syscalls explicitly excluded.

/// `mmap(2)` on `x86_64`.
pub const NR_MMAP: u32 = 9;
/// `mprotect(2)` on `x86_64`.
pub const NR_MPROTECT: u32 = 10;
/// `ioctl(2)` on `x86_64`.
pub const NR_IOCTL: u32 = 16;
/// `socket(2)` on `x86_64`.
pub const NR_SOCKET: u32 = 41;
/// `socketpair(2)` on `x86_64`.
pub const NR_SOCKETPAIR: u32 = 53;
/// `clone(2)` on `x86_64`.
pub const NR_CLONE: u32 = 56;

/// Unconditional allowed syscalls for Android apps on `x86_64` (strictly sorted).
///
/// Conditional syscalls (`socket` = 41, `socketpair` = 53, `clone` = 56) are
/// intentionally omitted here and enforced with argument filters by the compiler.
/// Note that x32 ABI syscalls (`nr | 0x4000_0000`) never match any entry here and
/// are unconditionally rejected.
pub const APP_UNCONDITIONAL: &[u32] = &[
    0,   // read
    1,   // write
    2,   // open
    3,   // close
    4,   // stat
    5,   // fstat
    8,   // lseek
    9,   // mmap
    10,  // mprotect
    11,  // munmap
    12,  // brk
    13,  // rt_sigaction
    14,  // rt_sigprocmask
    15,  // rt_sigreturn
    16,  // ioctl
    17,  // pread64
    18,  // pwrite64
    19,  // readv
    20,  // writev
    24,  // sched_yield
    25,  // mremap
    26,  // msync
    28,  // madvise
    32,  // dup
    35,  // nanosleep
    36,  // getitimer
    38,  // setitimer
    39,  // getpid
    40,  // sendfile
    42,  // connect
    44,  // sendto
    45,  // recvfrom
    46,  // sendmsg
    47,  // recvmsg
    48,  // shutdown
    49,  // bind
    50,  // listen
    51,  // getsockname
    52,  // getpeername
    54,  // setsockopt
    55,  // getsockopt
    58,  // vfork
    59,  // execve (required by debuggerd / crash_dump64)
    60,  // exit
    61,  // wait4
    62,  // kill
    63,  // uname
    72,  // fcntl
    73,  // flock
    74,  // fsync
    75,  // fdatasync
    76,  // truncate
    77,  // ftruncate
    79,  // getcwd
    80,  // chdir
    81,  // fchdir
    89,  // readlink
    91,  // fchmod
    95,  // umask
    96,  // gettimeofday
    97,  // getrlimit
    98,  // getrusage
    99,  // sysinfo
    100, // times
    102, // getuid
    104, // getgid
    107, // geteuid
    108, // getegid
    109, // setpgid
    110, // getppid
    112, // setsid
    115, // getgroups
    118, // getresuid
    120, // getresgid
    121, // getpgid
    124, // getsid
    125, // capget
    127, // rt_sigpending
    128, // rt_sigtimedwait
    129, // rt_sigqueueinfo
    130, // rt_sigsuspend
    131, // sigaltstack
    137, // statfs
    138, // fstatfs
    140, // getpriority
    141, // setpriority
    142, // sched_setparam
    143, // sched_getparam
    144, // sched_setscheduler
    145, // sched_getscheduler
    146, // sched_get_priority_max
    147, // sched_get_priority_min
    148, // sched_rr_get_interval
    149, // mlock (SQLCipher key pinning within RLIMIT_MEMLOCK)
    150, // munlock (SQLCipher key unpinning)
    157, // prctl
    158, // arch_prctl
    160, // setrlimit
    162, // sync
    186, // gettid
    187, // readahead
    200, // tkill
    202, // futex
    203, // sched_setaffinity
    204, // sched_getaffinity
    217, // getdents64
    218, // set_tid_address
    219, // restart_syscall
    221, // fadvise64
    222, // timer_create
    223, // timer_settime
    224, // timer_gettime
    225, // timer_getoverrun
    226, // timer_delete
    228, // clock_gettime
    229, // clock_getres
    230, // clock_nanosleep
    231, // exit_group
    233, // epoll_ctl
    234, // tgkill
    247, // waitid
    254, // inotify_add_watch
    255, // inotify_rm_watch
    257, // openat
    258, // mkdirat
    262, // newfstatat
    263, // unlinkat
    264, // renameat
    265, // linkat
    266, // symlinkat
    267, // readlinkat
    268, // fchmodat
    269, // faccessat
    270, // pselect6
    271, // ppoll
    277, // sync_file_range
    280, // utimensat
    281, // epoll_pwait
    283, // timerfd_create
    285, // fallocate
    286, // timerfd_settime
    287, // timerfd_gettime
    288, // accept4
    289, // signalfd4
    290, // eventfd2
    291, // epoll_create1
    292, // dup3
    293, // pipe2
    294, // inotify_init1
    295, // preadv
    296, // pwritev
    297, // rt_tgsigqueueinfo
    299, // recvmmsg
    302, // prlimit64
    306, // syncfs
    307, // sendmmsg
    309, // getcpu
    314, // sched_setattr
    315, // sched_getattr
    316, // renameat2
    317, // seccomp (strictly monotonic further tightening only)
    318, // getrandom
    319, // memfd_create
    323, // userfaultfd (ART CMC GC)
    324, // membarrier
    326, // copy_file_range
    327, // preadv2
    328, // pwritev2
    332, // statx
    424, // pidfd_send_signal
    434, // pidfd_open
    436, // close_range
    437, // openat2
    439, // faccessat2
    440, // process_madvise
    441, // epoll_pwait2
    444, // landlock_create_ruleset
    445, // landlock_add_rule
    446, // landlock_restrict_self
    452, // fchmodat2
    462, // mseal
];

/// Cold-path probe/fallback syscalls soft-denied with `SECCOMP_RET_ERRNO(ENOSYS)`
/// in the `App` profile on `x86_64` (strictly sorted).
///
/// The Linux kernel never executes any of these syscall handlers; every caller
/// handles `ENOSYS` via its built-in fallback without `SIGSYS`.
pub const APP_SOFT_DENY_ENOSYS: &[u32] = &[
    27,  // mincore
    93,  // fchown
    126, // capset
    188, // setxattr
    189, // lsetxattr
    190, // fsetxattr
    191, // getxattr
    192, // lgetxattr
    193, // fgetxattr
    194, // listxattr
    195, // llistxattr
    196, // flistxattr
    197, // removexattr
    198, // lremovexattr
    199, // fremovexattr
    275, // splice
    310, // process_vm_readv
];

/// Unconditional allowed syscalls for `IsolatedWorker` on `x86_64` (strictly sorted).
///
/// No `socket`, no `openat`, no `execve`, no `clone`. Conditional syscalls
/// (`ioctl` = Binder only, `mmap`/`mprotect` = no `PROT_EXEC`) are handled separately.
pub const ISOLATED_WORKER_UNCONDITIONAL: &[u32] = &[
    0,   // read
    1,   // write
    3,   // close
    5,   // fstat
    8,   // lseek
    11,  // munmap
    12,  // brk
    13,  // rt_sigaction
    14,  // rt_sigprocmask
    15,  // rt_sigreturn
    17,  // pread64
    18,  // pwrite64
    19,  // readv
    20,  // writev
    24,  // sched_yield
    28,  // madvise
    35,  // nanosleep
    39,  // getpid
    72,  // fcntl
    96,  // gettimeofday
    186, // gettid
    202, // futex
    219, // restart_syscall
    228, // clock_gettime
    229, // clock_getres
    230, // clock_nanosleep
    231, // exit_group
    233, // epoll_ctl
    234, // tgkill
    271, // ppoll
    281, // epoll_pwait
    318, // getrandom
];
