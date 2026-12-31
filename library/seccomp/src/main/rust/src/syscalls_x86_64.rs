#![forbid(unsafe_code)]
//! Explicit `x86_64` (`AUDIT_ARCH_X86_64`) Linux syscall allowlist tables.
//!
//! Numbers verified against Android NDK 29 `<asm/unistd_64.h>` for
//! `x86_64-linux-android` and audited against AOSP bionic's app baseline,
//! with high-risk and unused kernel attack-surface syscalls explicitly excluded.

/// `mmap(2)` on `x86_64`.
pub const NR_MMAP: u32 = 9;
/// `mprotect(2)` on `x86_64`.
pub const NR_MPROTECT: u32 = 10;
/// `ioctl(2)` on `x86_64`.
pub const NR_IOCTL: u32 = 16;
/// `socket(2)` on `x86_64`.
pub const NR_SOCKET: u32 = 41;
/// `sendto(2)` on `x86_64`.
pub const NR_SENDTO: u32 = 44;
/// `recvfrom(2)` on `x86_64`.
pub const NR_RECVFROM: u32 = 45;
/// `socketpair(2)` on `x86_64`.
pub const NR_SOCKETPAIR: u32 = 53;
/// `clone(2)` on `x86_64`.
pub const NR_CLONE: u32 = 56;
/// `prctl(2)` on `x86_64`.
pub const NR_PRCTL: u32 = 157;

/// Unconditional allowed syscalls for Android apps on `x86_64` (strictly sorted).
///
/// Conditional syscalls (`ioctl` = 16, `socket` = 41, `sendto` = 44, `recvfrom` = 45,
/// `socketpair` = 53, `clone` = 56, `prctl` = 157) and capability-gated tables
/// (`APP_NET_SOCKETS`) are omitted here and enforced by the compiler. Note that x32 ABI syscalls
/// (`nr | 0x4000_0000`) never match any entry here and are unconditionally rejected.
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
    42,  // connect
    46,  // sendmsg
    47,  // recvmsg
    48,  // shutdown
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
    110, // getppid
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
    143, // sched_getparam
    145, // sched_getscheduler
    146, // sched_get_priority_max
    147, // sched_get_priority_min
    148, // sched_rr_get_interval
    158, // arch_prctl
    160, // setrlimit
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
    265, // linkat (libc++_shared.so std::filesystem)
    266, // symlinkat (libc++_shared.so std::filesystem + JGit)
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
    289, // signalfd4
    290, // eventfd2
    291, // epoll_create1
    292, // dup3
    293, // pipe2
    294, // inotify_init1
    295, // preadv
    296, // pwritev
    297, // rt_tgsigqueueinfo
    302, // prlimit64
    309, // getcpu
    315, // sched_getattr
    316, // renameat2
    317, // seccomp (strictly monotonic further tightening only)
    318, // getrandom
    319, // memfd_create
    324, // membarrier
    327, // preadv2
    328, // pwritev2
    332, // statx
    436, // close_range
    437, // openat2
    439, // faccessat2
    440, // process_madvise
    441, // epoll_pwait2
    452, // fchmodat2
    462, // mseal
];

/// Server/batch socket syscalls on `x86_64` permitted only when `ALLOW_NET` or
/// `ALLOW_BLUETOOTH` is set (strictly sorted).
pub const APP_NET_SOCKETS: &[u32] = &[
    43,  // accept
    49,  // bind
    50,  // listen
    288, // accept4
    299, // recvmmsg
    307, // sendmmsg
];

/// Exploit-only, privilege-escalation, and container-escape syscalls hard-denied
/// (`SECCOMP_RET_TRAP` / `SECCOMP_RET_KILL_PROCESS`) in the `App` profile on `x86_64`
/// (strictly sorted).
///
/// Every other unlisted native syscall (including OEM HAL/GPU probes and future Linux 6.15+
/// syscalls) returns `SECCOMP_RET_ERRNO(ENOSYS)` without executing any kernel handler;
/// x32 ABI syscalls (`nr >= 0x4000_0000`) remain hard-denied.
pub const APP_HARD_DENY: &[u32] = &[
    101, // ptrace
    103, // syslog
    105, // setuid
    106, // setgid
    113, // setreuid
    114, // setregid
    116, // setgroups
    117, // setresuid
    119, // setresgid
    122, // setfsuid
    123, // setfsgid
    133, // mknod
    135, // personality
    155, // pivot_root
    159, // adjtimex
    161, // chroot
    163, // acct
    164, // settimeofday
    165, // mount
    166, // umount2
    167, // swapon
    168, // swapoff
    169, // reboot
    170, // sethostname
    171, // setdomainname
    175, // init_module
    176, // delete_module
    179, // quotactl
    227, // clock_settime
    246, // kexec_load
    248, // add_key
    249, // request_key
    250, // keyctl
    259, // mknodat
    272, // unshare
    298, // perf_event_open
    305, // clock_adjtime
    308, // setns
    311, // process_vm_writev
    313, // finit_module
    320, // kexec_file_load
    321, // bpf
    322, // execveat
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

/// Unconditional allowed syscalls for `IsolatedWorker` on `x86_64` (strictly sorted).
///
/// No `socket`, no `openat`, no `execve`, no `clone`, no `prctl`. Conditional syscalls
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
