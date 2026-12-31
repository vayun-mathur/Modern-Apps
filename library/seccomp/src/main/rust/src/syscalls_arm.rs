#![forbid(unsafe_code)]
//! Explicit 32-bit ARM EABI (`armeabi-v7a`, `AUDIT_ARCH_ARM`) Linux syscall allowlist tables.
//!
//! Numbers verified against Android NDK 29 `<asm/unistd.h>` for
//! `armv7a-linux-androideabi` and audited against AOSP bionic's app baseline,
//! including ARM private syscalls (`__ARM_NR_cacheflush`, `__ARM_NR_set_tls`).

/// `ioctl(2)` on 32-bit ARM.
pub const NR_IOCTL: u32 = 54;
/// `clone(2)` on 32-bit ARM.
pub const NR_CLONE: u32 = 120;
/// `mprotect(2)` on 32-bit ARM.
pub const NR_MPROTECT: u32 = 125;
/// `prctl(2)` on 32-bit ARM.
pub const NR_PRCTL: u32 = 172;
/// `mmap2(2)` on 32-bit ARM.
pub const NR_MMAP2: u32 = 192;
/// `socket(2)` on 32-bit ARM.
pub const NR_SOCKET: u32 = 281;
/// `socketpair(2)` on 32-bit ARM.
pub const NR_SOCKETPAIR: u32 = 288;
/// `sendto(2)` on 32-bit ARM.
pub const NR_SENDTO: u32 = 290;
/// `recvfrom(2)` on 32-bit ARM.
pub const NR_RECVFROM: u32 = 292;

/// Unconditional allowed syscalls for Android apps on 32-bit ARM (strictly sorted).
///
/// Conditional syscalls (`ioctl` = 54, `clone` = 120, `prctl` = 172, `socket` = 281,
/// `socketpair` = 288, `sendto` = 290, `recvfrom` = 292) and capability-gated tables
/// (`APP_NET_SOCKETS`) are omitted here and enforced by the compiler.
pub const APP_UNCONDITIONAL: &[u32] = &[
    0,           // restart_syscall
    1,           // exit
    2,           // fork
    3,           // read
    4,           // write
    5,           // open
    6,           // close
    8,           // creat
    10,          // unlink
    11,          // execve (required by debuggerd / crash_dump32)
    12,          // chdir
    19,          // lseek
    20,          // getpid
    24,          // getuid
    33,          // access
    37,          // kill
    38,          // rename
    39,          // mkdir
    41,          // dup
    42,          // pipe
    43,          // times
    45,          // brk
    55,          // fcntl
    60,          // umask
    63,          // dup2
    64,          // getppid
    67,          // sigaction
    75,          // setrlimit
    77,          // getrusage
    78,          // gettimeofday
    85,          // readlink
    91,          // munmap
    92,          // truncate
    94,          // fchmod
    96,          // getpriority
    97,          // setpriority
    104,         // setitimer
    105,         // getitimer
    106,         // stat
    114,         // wait4
    116,         // sysinfo
    118,         // fsync
    119,         // sigreturn
    122,         // uname
    125,         // mprotect
    132,         // getpgid
    133,         // fchdir
    140,         // _llseek
    142,         // _newselect
    143,         // flock
    144,         // msync
    145,         // readv
    146,         // writev
    147,         // getsid
    148,         // fdatasync
    155,         // sched_getparam
    157,         // sched_getscheduler
    158,         // sched_yield
    159,         // sched_get_priority_max
    160,         // sched_get_priority_min
    161,         // sched_rr_get_interval
    162,         // nanosleep
    163,         // mremap
    168,         // poll
    173,         // rt_sigreturn
    174,         // rt_sigaction
    175,         // rt_sigprocmask
    176,         // rt_sigpending
    177,         // rt_sigtimedwait
    178,         // rt_sigqueueinfo
    179,         // rt_sigsuspend
    180,         // pread64
    181,         // pwrite64
    183,         // getcwd
    184,         // capget
    186,         // sigaltstack
    190,         // vfork
    191,         // ugetrlimit
    192,         // mmap2
    193,         // truncate64
    194,         // ftruncate64
    195,         // stat64
    196,         // lstat64
    197,         // fstat64
    199,         // getuid32
    200,         // getgid32
    201,         // geteuid32
    202,         // getegid32
    205,         // getgroups32
    209,         // getresuid32
    211,         // getresgid32
    217,         // getdents64
    220,         // madvise
    221,         // fcntl64
    224,         // gettid
    225,         // readahead
    238,         // tkill
    240,         // futex
    241,         // sched_setaffinity
    242,         // sched_getaffinity
    248,         // exit_group
    250,         // epoll_create
    251,         // epoll_ctl
    252,         // epoll_wait
    256,         // set_tid_address
    257,         // timer_create
    258,         // timer_settime
    259,         // timer_gettime
    260,         // timer_getoverrun
    261,         // timer_delete
    263,         // clock_gettime
    264,         // clock_getres
    265,         // clock_nanosleep
    266,         // statfs64
    267,         // fstatfs64
    268,         // tgkill
    270,         // arm_fadvise64_64
    280,         // waitid
    283,         // connect
    286,         // getsockname
    287,         // getpeername
    293,         // shutdown
    294,         // setsockopt
    295,         // getsockopt
    296,         // sendmsg
    297,         // recvmsg
    316,         // inotify_init
    317,         // inotify_add_watch
    318,         // inotify_rm_watch
    322,         // openat
    323,         // mkdirat
    327,         // fstatat64
    328,         // unlinkat
    329,         // renameat
    330,         // linkat (libc++_shared.so std::filesystem)
    331,         // symlinkat (libc++_shared.so std::filesystem + JGit)
    332,         // readlinkat
    333,         // fchmodat
    334,         // faccessat
    335,         // pselect6
    336,         // ppoll
    341,         // sync_file_range2
    345,         // getcpu
    346,         // epoll_pwait
    348,         // utimensat
    350,         // timerfd_create
    351,         // eventfd
    352,         // fallocate
    353,         // timerfd_settime
    354,         // timerfd_gettime
    355,         // signalfd4
    356,         // eventfd2
    357,         // epoll_create1
    358,         // dup3
    359,         // pipe2
    360,         // inotify_init1
    361,         // preadv
    362,         // pwritev
    363,         // rt_tgsigqueueinfo
    369,         // prlimit64
    381,         // sched_getattr
    382,         // renameat2
    383,         // seccomp (strictly monotonic further tightening only)
    384,         // getrandom
    385,         // memfd_create
    389,         // membarrier
    392,         // preadv2
    393,         // pwritev2
    397,         // statx
    403,         // clock_gettime64
    406,         // clock_getres_time64
    407,         // clock_nanosleep_time64
    408,         // timer_gettime64
    409,         // timer_settime64
    410,         // timerfd_gettime64
    411,         // timerfd_settime64
    412,         // utimensat_time64
    413,         // pselect6_time64
    414,         // ppoll_time64
    421,         // rt_sigtimedwait_time64
    422,         // futex_time64
    423,         // sched_rr_get_interval_time64
    436,         // close_range
    437,         // openat2
    439,         // faccessat2
    440,         // process_madvise
    441,         // epoll_pwait2
    452,         // fchmodat2
    0x000F_0002, // __ARM_NR_cacheflush
    0x000F_0005, // __ARM_NR_set_tls
];

/// Server/batch socket syscalls on 32-bit ARM permitted only when `ALLOW_NET` or
/// `ALLOW_BLUETOOTH` is set (strictly sorted).
pub const APP_NET_SOCKETS: &[u32] = &[
    282, // bind
    284, // listen
    365, // recvmmsg
    366, // accept4
    374, // sendmmsg
    417, // recvmmsg_time64
];

/// AOSP-allowed probe/fallback syscalls soft-denied with `SECCOMP_RET_ERRNO(ENOSYS)`
/// in the `App` profile on 32-bit ARM (strictly sorted).
///
/// The Linux kernel never executes any of these syscall handlers; callers take their
/// built-in fallback on `ENOSYS` without `SIGSYS`.
pub const APP_SOFT_DENY_ENOSYS: &[u32] = &[
    36,  // sync
    57,  // setpgid
    66,  // setsid
    95,  // fchown
    150, // mlock
    151, // munlock
    152, // mlockall
    153, // munlockall
    154, // sched_setparam
    156, // sched_setscheduler
    185, // capset
    187, // sendfile
    207, // fchown32
    219, // mincore
    226, // setxattr
    227, // lsetxattr
    228, // fsetxattr
    229, // getxattr
    230, // lgetxattr
    231, // fgetxattr
    232, // listxattr
    233, // llistxattr
    234, // flistxattr
    235, // removexattr
    236, // lremovexattr
    237, // fremovexattr
    239, // sendfile64
    243, // io_setup
    244, // io_destroy
    245, // io_getevents
    246, // io_submit
    247, // io_cancel
    314, // ioprio_set
    315, // ioprio_get
    325, // fchownat
    340, // splice
    342, // tee
    343, // vmsplice
    373, // syncfs
    376, // process_vm_readv
    380, // sched_setattr
    388, // userfaultfd
    390, // mlock2
    391, // copy_file_range
    399, // io_pgetevents
    416, // io_pgetevents_time64
    424, // pidfd_send_signal
    434, // pidfd_open
    435, // clone3
    438, // pidfd_getfd
    444, // landlock_create_ruleset
    445, // landlock_add_rule
    446, // landlock_restrict_self
    463, // setxattrat
    464, // getxattrat
    465, // listxattrat
    466, // removexattrat
];

/// Unconditional allowed syscalls for `IsolatedWorker` on 32-bit ARM (strictly sorted).
///
/// No `socket`, no `openat`, no `execve`, no `clone`, no `prctl`. Conditional syscalls
/// (`ioctl` = Binder only, `mmap2`/`mprotect` = no `PROT_EXEC`) are handled separately.
pub const ISOLATED_WORKER_UNCONDITIONAL: &[u32] = &[
    0,           // restart_syscall
    1,           // exit
    3,           // read
    4,           // write
    6,           // close
    19,          // lseek
    20,          // getpid
    45,          // brk
    78,          // gettimeofday
    91,          // munmap
    119,         // sigreturn
    140,         // _llseek
    145,         // readv
    146,         // writev
    158,         // sched_yield
    162,         // nanosleep
    173,         // rt_sigreturn
    174,         // rt_sigaction
    175,         // rt_sigprocmask
    180,         // pread64
    181,         // pwrite64
    197,         // fstat64
    220,         // madvise
    221,         // fcntl64
    224,         // gettid
    240,         // futex
    248,         // exit_group
    251,         // epoll_ctl
    263,         // clock_gettime
    264,         // clock_getres
    265,         // clock_nanosleep
    268,         // tgkill
    336,         // ppoll
    346,         // epoll_pwait
    384,         // getrandom
    403,         // clock_gettime64
    406,         // clock_getres_time64
    407,         // clock_nanosleep_time64
    414,         // ppoll_time64
    422,         // futex_time64
    0x000F_0005, // __ARM_NR_set_tls
];
