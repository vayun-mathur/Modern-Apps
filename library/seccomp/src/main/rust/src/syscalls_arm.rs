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
    285, // accept
    365, // recvmmsg
    366, // accept4
    374, // sendmmsg
    417, // recvmmsg_time64
];

/// Exploit-only, privilege-escalation, and container-escape syscalls hard-denied
/// (`SECCOMP_RET_TRAP` / `SECCOMP_RET_KILL_PROCESS`) in the `App` profile on 32-bit ARM
/// (strictly sorted).
///
/// Every other unlisted syscall (including OEM HAL/GPU probes and future Linux 6.15+
/// syscalls) returns `SECCOMP_RET_ERRNO(ENOSYS)` without executing any kernel handler.
pub const APP_HARD_DENY: &[u32] = &[
    14,  // mknod
    21,  // mount
    23,  // setuid
    26,  // ptrace
    46,  // setgid
    51,  // acct
    52,  // umount2
    61,  // chroot
    70,  // setreuid
    71,  // setregid
    74,  // sethostname
    79,  // settimeofday
    81,  // setgroups
    87,  // swapon
    88,  // reboot
    103, // syslog
    115, // swapoff
    121, // setdomainname
    124, // adjtimex
    128, // init_module
    129, // delete_module
    131, // quotactl
    136, // personality
    138, // setfsuid
    139, // setfsgid
    164, // setresuid
    170, // setresgid
    203, // setreuid32
    204, // setregid32
    206, // setgroups32
    208, // setresuid32
    210, // setresgid32
    213, // setuid32
    214, // setgid32
    215, // setfsuid32
    216, // setfsgid32
    218, // pivot_root
    262, // clock_settime
    309, // add_key
    310, // request_key
    311, // keyctl
    324, // mknodat
    337, // unshare
    347, // kexec_load
    364, // perf_event_open
    372, // clock_adjtime
    375, // setns
    377, // process_vm_writev
    379, // finit_module
    386, // bpf
    387, // execveat
    401, // kexec_file_load
    404, // clock_settime64
    405, // clock_adjtime64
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
