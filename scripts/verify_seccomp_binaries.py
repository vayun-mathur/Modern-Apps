#!/usr/bin/env python3
"""Static ELF binary verifier for Modern-Apps `:library:seccomp`.

Parses `library/seccomp/src/main/rust/src/syscalls_{aarch64,arm,x86_64}.rs`
directly (single source of truth), scans all `.so` libraries across repo build
outputs and Gradle AAR caches for `arm64-v8a`, `armeabi-v7a`, and `x86_64`, and
verifies using Android NDK `llvm-nm` + `llvm-objdump`:
  1. 0 hard-denied libc syscall imports (distinguishing ALLOW vs
     ENOSYS_FALLBACK(unlisted) vs HARD_DENY).
  2. 0 hard-denied or unresolved `syscall(NR, ...)` call sites on `arm64-v8a`
     and `x86_64`.
  3. 0 raw inline `svc #0` (`arm64-v8a`) or `syscall` (`x86_64`) instructions
     outside `libma_seccomp.so`.

Exits 0 only when 100% clean across all discovered binaries and ABIs.
"""

from __future__ import annotations

import argparse
import concurrent.futures
import hashlib
import os
import re
import subprocess
import sys
import tempfile
import zipfile
from dataclasses import dataclass, field
from pathlib import Path

ABIS = ("arm64-v8a", "armeabi-v7a", "x86_64")

ABI_TO_RUST_FILE = {
    "arm64-v8a": "syscalls_aarch64.rs",
    "armeabi-v7a": "syscalls_arm.rs",
    "x86_64": "syscalls_x86_64.rs",
}

RUST_TRIPLE_TO_ABI = {
    "aarch64-linux-android": "arm64-v8a",
    "armv7-linux-androideabi": "armeabi-v7a",
    "x86_64-linux-android": "x86_64",
}

# Libraries allowed to emit raw inline `svc #0` / `syscall` instructions
# (none currently; `libma_seccomp.so` itself is exempt by policy).
RAW_SYSCALL_EXEMPT_LIBS = {"libma_seccomp.so"}

# Retired third-party native libraries that may still linger in shared host
# Gradle caches from older commits, skipped only during external cache scans
# (`is_repo=False`). Any occurrence inside repo build outputs or APKs still
# fails verification.
RETIRED_CACHE_ONLY_LIBS = {"libsqlcipher.so"}

# Bionic libc symbols whose name collides with a Linux syscall name, but whose
# Bionic implementation does NOT invoke that kernel syscall (verified against
# AOSP `bionic/libc/bionic/`).
BIONIC_USERSPACE_ONLY_SYMS = {
    "syslog",  # userspace logd writer (`syslog.cpp`); kernel `__NR_syslog` is `klogctl`
}

# Bionic libc wrappers that map onto a different Linux kernel syscall name.
# Verified against AOSP Bionic (`bionic/libc/bionic/` and `SYSCALLS.TXT`).
BIONIC_WRAPPER_TO_SYSCALL: dict[str, dict[str, str]] = {
    "common": {
        "nice": "setpriority",
        "open": "openat",
        "open64": "openat",
        "__open_2": "openat",
        "__openat_2": "openat",
        "creat": "openat",
        "creat64": "openat",
        "openat64": "openat",
        "pread": "pread64",
        "__pread_chk": "pread64",
        "__pread64_chk": "pread64",
        "pwrite": "pwrite64",
        "__pwrite_chk": "pwrite64",
        "__pwrite64_chk": "pwrite64",
        "preadv64": "preadv",
        "pwritev64": "pwritev",
        "preadv64v2": "preadv2",
        "pwritev64v2": "pwritev2",
        "__read_chk": "read",
        "__write_chk": "write",
        "__recvfrom_chk": "recvfrom",
        "__sendto_chk": "sendto",
        "__recv_chk": "recvfrom",
        "__send_chk": "sendto",
        "__getcwd_chk": "getcwd",
        "__readlink_chk": "readlinkat",
        "__readlinkat_chk": "readlinkat",
        "__poll_chk": "ppoll",
        "__ppoll_chk": "ppoll",
        "__umask_chk": "umask",
        "access": "faccessat",
        "chmod": "fchmodat",
        "mkdir": "mkdirat",
        "rmdir": "unlinkat",
        "unlink": "unlinkat",
        "rename": "renameat",
        "link": "linkat",
        "symlink": "symlinkat",
        "readlink": "readlinkat",
        "dup2": "dup3",
        "pipe": "pipe2",
        "poll": "ppoll",
        "select": "pselect6",
        "epoll_create": "epoll_create1",
        "epoll_wait": "epoll_pwait",
        "inotify_init": "inotify_init1",
        "eventfd": "eventfd2",
        "signalfd": "signalfd4",
        "accept": "accept4",
        "fork": "clone",
        "vfork": "clone",
        "wait": "wait4",
        "waitpid": "wait4",
        "wait3": "wait4",
        "sleep": "nanosleep",
        "usleep": "nanosleep",
        "utime": "utimensat",
        "utimes": "utimensat",
        "futimes": "utimensat",
        "futimens": "utimensat",
        "lutimes": "utimensat",
        "raise": "tgkill",
        "signal": "rt_sigaction",
        "sigaction": "rt_sigaction",
        "sigaction64": "rt_sigaction",
        "sigprocmask": "rt_sigprocmask",
        "sigprocmask64": "rt_sigprocmask",
        "sigpending": "rt_sigpending",
        "sigpending64": "rt_sigpending",
        "sigsuspend": "rt_sigsuspend",
        "sigsuspend64": "rt_sigsuspend",
        "sigtimedwait": "rt_sigtimedwait",
        "sigtimedwait64": "rt_sigtimedwait",
        "sigwaitinfo": "rt_sigtimedwait",
        "sigwaitinfo64": "rt_sigtimedwait",
        "sigqueue": "rt_sigqueueinfo",
        "fallocate64": "fallocate",
        "posix_fallocate": "fallocate",
        "posix_fallocate64": "fallocate",
        "getrlimit64": "prlimit64",
        "setrlimit64": "prlimit64",
        "prlimit": "prlimit64",
        "getentropy": "getrandom",
        "time": "clock_gettime",
        "getdents": "getdents64",
        "sched_getcpu": "getcpu",
        "execv": "execve",
        "execvp": "execve",
        "execvpe": "execve",
        "execl": "execve",
        "execlp": "execve",
        "execle": "execve",
        "posix_spawn": "execve",
        "posix_spawnp": "execve",
        "system": "execve",
        "popen": "execve",
        "chown": "fchownat",
        "lchown": "fchownat",
        "mknod": "mknodat",
        "umount": "umount2",
        "klogctl": "syslog",
        "seteuid": "setresuid",
        "setegid": "setresgid",
        "recv": "recvfrom",
        "send": "sendto",
        "_exit": "exit_group",
        "_Exit": "exit_group",
        "sbrk": "brk",
        "lockf": "fcntl",
        "lockf64": "fcntl",
    },
    "arm64-v8a": {
        "stat": "newfstatat",
        "stat64": "newfstatat",
        "lstat": "newfstatat",
        "lstat64": "newfstatat",
        "fstatat": "newfstatat",
        "fstatat64": "newfstatat",
        "fstat64": "fstat",
        "statfs64": "statfs",
        "fstatfs64": "fstatfs",
        "lseek64": "lseek",
        "truncate64": "truncate",
        "ftruncate64": "ftruncate",
        "posix_fadvise": "fadvise64",
        "posix_fadvise64": "fadvise64",
        "mmap64": "mmap",
        "sendfile64": "sendfile",
        "fcntl64": "fcntl",
    },
    "x86_64": {
        "stat": "newfstatat",
        "stat64": "newfstatat",
        "lstat": "newfstatat",
        "lstat64": "newfstatat",
        "fstatat": "newfstatat",
        "fstatat64": "newfstatat",
        "fstat64": "fstat",
        "statfs64": "statfs",
        "fstatfs64": "fstatfs",
        "lseek64": "lseek",
        "truncate64": "truncate",
        "ftruncate64": "ftruncate",
        "posix_fadvise": "fadvise64",
        "posix_fadvise64": "fadvise64",
        "mmap64": "mmap",
        "sendfile64": "sendfile",
        "fcntl64": "fcntl",
    },
    "armeabi-v7a": {
        "stat": "stat64",
        "lstat": "lstat64",
        "fstat": "fstat64",
        "fstatat": "fstatat64",
        "statfs": "statfs64",
        "fstatfs": "fstatfs64",
        "lseek64": "_llseek",
        "ftruncate": "ftruncate64",
        "mmap": "mmap2",
        "mmap64": "mmap2",
        "posix_fadvise": "arm_fadvise64_64",
        "posix_fadvise64": "arm_fadvise64_64",
        "getrlimit": "ugetrlimit",
        "fchown": "fchown32",
        "getuid": "getuid32",
        "getgid": "getgid32",
        "geteuid": "geteuid32",
        "getegid": "getegid32",
        "getgroups": "getgroups32",
        "getresuid": "getresuid32",
        "getresgid": "getresgid32",
        "setuid": "setuid32",
        "setgid": "setgid32",
        "setreuid": "setreuid32",
        "setregid": "setregid32",
        "setresuid": "setresuid32",
        "setresgid": "setresgid32",
        "setgroups": "setgroups32",
    },
}


@dataclass
class AbiPolicy:
    abi: str
    allow_nrs: set[int]
    net_socket_nrs: set[int]
    hard_deny_nrs: set[int]
    nr_to_name: dict[int, str]
    name_to_nr: dict[str, int]

    def classify_nr(self, nr: int) -> str:
        if nr in self.allow_nrs or nr in self.net_socket_nrs:
            return "ALLOW"
        if nr in self.hard_deny_nrs or (self.abi == "x86_64" and nr >= 0x4000_0000):
            return "HARD_DENY"
        return "ENOSYS_FALLBACK"

    def nr_name(self, nr: int) -> str:
        return self.nr_to_name.get(nr, f"unknown_{nr}")


@dataclass
class BinaryFinding:
    abi: str
    lib_name: str
    source_path: str
    allow_imports: set[str] = field(default_factory=set)
    enosys_imports: set[str] = field(default_factory=set)
    hard_deny_imports: set[str] = field(default_factory=set)
    syscall_sites_allow: list[tuple[str, int, str]] = field(default_factory=list)
    syscall_sites_enosys: list[tuple[str, int, str]] = field(default_factory=list)
    syscall_sites_hard: list[tuple[str, int, str]] = field(default_factory=list)
    syscall_sites_unresolved: list[tuple[str, str]] = field(default_factory=list)
    raw_syscall_insns: list[tuple[str, str]] = field(default_factory=list)


def find_ndk_llvm_bin(ndk_override: str | None) -> tuple[Path, Path]:
    if ndk_override:
        ndk = Path(ndk_override)
    else:
        sdk = Path(os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or Path.home() / "Android/Sdk")
        ndks = sorted((sdk / "ndk").glob("*")) if (sdk / "ndk").is_dir() else []
        if not ndks:
            sys.exit(f"ERROR: Could not locate Android NDK under {sdk / 'ndk'}")
        ndk = ndks[-1]
    prebuilt = ndk / "toolchains/llvm/prebuilt/linux-x86_64"
    llvm_bin = prebuilt / "bin"
    sysroot_inc = prebuilt / "sysroot/usr/include"
    if not (llvm_bin / "llvm-nm").is_file() or not (llvm_bin / "llvm-objdump").is_file():
        sys.exit(f"ERROR: Missing llvm-nm / llvm-objdump in {llvm_bin}")
    return llvm_bin, sysroot_inc


def parse_ndk_unistd(abi: str, sysroot_inc: Path) -> tuple[dict[int, str], dict[str, int]]:
    nr_to_name: dict[int, str] = {}
    name_to_nr: dict[str, int] = {}

    if abi == "arm64-v8a":
        header = sysroot_inc / "asm-generic/unistd.h"
        pat = re.compile(r"^#define\s+__NR_([a-zA-Z0-9_]+)\s+(\d+)\b")
    elif abi == "x86_64":
        header = sysroot_inc / "x86_64-linux-android/asm/unistd_64.h"
        pat = re.compile(r"^#define\s+__NR_([a-zA-Z0-9_]+)\s+(\d+)\b")
    else:
        header = sysroot_inc / "arm-linux-androideabi/asm/unistd-eabi.h"
        pat = re.compile(r"^#define\s+__NR_([a-zA-Z0-9_]+)\s+\(__NR_SYSCALL_BASE\s*\+\s*(\d+)\)")

    for line in header.read_text(encoding="utf-8").splitlines():
        m = pat.match(line.strip())
        if not m:
            continue
        name, num_s = m.group(1), m.group(2)
        if name in ("syscalls", "arch_specific_syscall", "SYSCALL_BASE"):
            continue
        nr = int(num_s)
        nr_to_name.setdefault(nr, name)
        name_to_nr.setdefault(name, nr)

    if abi == "armeabi-v7a":
        nr_to_name[0x000F_0002] = "__ARM_NR_cacheflush"
        nr_to_name[0x000F_0005] = "__ARM_NR_set_tls"
        name_to_nr["__ARM_NR_cacheflush"] = 0x000F_0002
        name_to_nr["__ARM_NR_set_tls"] = 0x000F_0005

    # Linux 6.13+ unified syscall numbers (not yet present in NDK 29 headers).
    for nr, name in (
        (463, "setxattrat"),
        (464, "getxattrat"),
        (465, "listxattrat"),
        (466, "removexattrat"),
    ):
        nr_to_name.setdefault(nr, name)
        name_to_nr.setdefault(name, nr)

    return nr_to_name, name_to_nr


def parse_rust_array(text: str, const_name: str) -> set[int]:
    m = re.search(rf"pub const {const_name}:\s*&\[u32\]\s*=\s*&\[(.*?)\];", text, re.S)
    if not m:
        raise RuntimeError(f"Could not find `pub const {const_name}` in Rust policy file")
    nrs: set[int] = set()
    for line in m.group(1).splitlines():
        code = line.split("//", 1)[0].strip()
        if not code:
            continue
        for tok in code.split(","):
            tok = tok.strip().replace("_", "")
            if not tok:
                continue
            nrs.add(int(tok, 0))
    return nrs


def parse_rust_const_u32(text: str, const_name: str) -> int:
    m = re.search(rf"pub const {const_name}:\s*u32\s*=\s*([0-9a-fA-Fx_]+);", text)
    if not m:
        raise RuntimeError(f"Could not find `pub const {const_name}` in Rust policy file")
    return int(m.group(1).replace("_", ""), 0)


def load_policies(repo_root: Path, sysroot_inc: Path) -> dict[str, AbiPolicy]:
    rust_dir = repo_root / "library/seccomp/src/main/rust/src"
    policies: dict[str, AbiPolicy] = {}
    for abi in ABIS:
        src = (rust_dir / ABI_TO_RUST_FILE[abi]).read_text(encoding="utf-8")
        allow_nrs = parse_rust_array(src, "APP_UNCONDITIONAL")
        # Conditional App syscalls (ioctl, socket, socketpair, clone, prctl, sendto, recvfrom)
        # are allowed with argument filters.
        for cname in (
            "NR_IOCTL",
            "NR_SOCKET",
            "NR_SOCKETPAIR",
            "NR_CLONE",
            "NR_PRCTL",
            "NR_SENDTO",
            "NR_RECVFROM",
        ):
            allow_nrs.add(parse_rust_const_u32(src, cname))
        net_socket_nrs = parse_rust_array(src, "APP_NET_SOCKETS")
        hard_deny_nrs = parse_rust_array(src, "APP_HARD_DENY")
        nr_to_name, name_to_nr = parse_ndk_unistd(abi, sysroot_inc)
        policies[abi] = AbiPolicy(
            abi=abi,
            allow_nrs=allow_nrs,
            net_socket_nrs=net_socket_nrs,
            hard_deny_nrs=hard_deny_nrs,
            nr_to_name=nr_to_name,
            name_to_nr=name_to_nr,
        )
    return policies


def collect_so_files(repo_root: Path, extra_dirs: list[Path], tmpdir: Path) -> list[tuple[str, str, Path, str]]:
    """Collect unique `(abi, lib_name, local_path, display_source)` tuples."""
    found: list[tuple[str, str, Path, str]] = []
    seen_hashes: set[tuple[str, str, str]] = set()

    def register_bytes(
        abi: str,
        lib_name: str,
        data: bytes,
        display: str,
        existing: Path | None = None,
        is_repo: bool = True,
    ) -> None:
        if abi not in ABIS or not lib_name.endswith(".so"):
            return
        if not is_repo and lib_name in RETIRED_CACHE_ONLY_LIBS:
            return
        digest = hashlib.sha256(data).hexdigest()
        key = (abi, lib_name, digest)
        if key in seen_hashes:
            return
        seen_hashes.add(key)
        if existing is not None:
            found.append((abi, lib_name, existing, display))
        else:
            out = tmpdir / abi / f"{digest[:12]}_{lib_name}"
            out.parent.mkdir(parents=True, exist_ok=True)
            out.write_bytes(data)
            found.append((abi, lib_name, out, display))

    def scan_dir(root: Path, is_repo: bool) -> None:
        if not root.is_dir():
            return
        for dirpath, dirnames, filenames in os.walk(root):
            dp = Path(dirpath)
            if is_repo:
                # Skip huge/irrelevant directories inside repo root.
                dirnames[:] = [
                    d for d in dirnames
                    if d not in (".git", ".gradle", ".kotlin", "metadata_data", "third_party", "analysis")
                ]
                # Inside target/, only descend into Android cross-compilation triples.
                if dp == repo_root / "target":
                    dirnames[:] = [d for d in dirnames if d in RUST_TRIPLE_TO_ABI]
                elif dp.parent == repo_root / "target" and dp.name in RUST_TRIPLE_TO_ABI:
                    dirnames[:] = [d for d in dirnames if d in ("release", "fast")]
                elif dp.parent.parent == repo_root / "target":
                    dirnames[:] = []  # don't descend into deps/ or build/ proc-macros
            for fn in filenames:
                p = dp / fn
                if fn.endswith(".so"):
                    abi = None
                    if dp.name in ABIS:
                        abi = dp.name
                    elif dp.parent.name in RUST_TRIPLE_TO_ABI and dp.name in ("release", "fast"):
                        abi = RUST_TRIPLE_TO_ABI[dp.parent.name]
                    if abi:
                        try:
                            data = p.read_bytes()
                        except OSError:
                            continue
                        if data[:4] == b"\x7fELF":
                            register_bytes(abi, fn, data, str(p), existing=p, is_repo=is_repo)
                elif fn.endswith(".aar") or (is_repo and fn.endswith(".apk")):
                    try:
                        with zipfile.ZipFile(p) as zf:
                            for member in zf.namelist():
                                if not member.endswith(".so"):
                                    continue
                                parts = member.split("/")
                                if len(parts) == 3 and parts[0] in ("jni", "lib") and parts[1] in ABIS:
                                    data = zf.read(member)
                                    if data[:4] == b"\x7fELF":
                                        register_bytes(parts[1], parts[2], data, f"{p}!/{member}", is_repo=is_repo)
                    except (zipfile.BadZipFile, OSError):
                        continue

    # 1. Repo build outputs + target/<android-triple>/{release,fast}
    scan_dir(repo_root, is_repo=True)

    # 2. Gradle AAR caches (GRADLE_USER_HOME, ~/.gradle, g2-gradle-cache)
    cache_candidates: list[Path] = []
    if os.environ.get("GRADLE_USER_HOME"):
        cache_candidates.append(Path(os.environ["GRADLE_USER_HOME"]) / "caches")
    cache_candidates.append(Path.home() / ".gradle/caches")
    cache_candidates.append(
        Path.home() / ".local/share/containers/storage/volumes/g2-gradle-cache/_data/caches"
    )
    visited_real: set[Path] = set()
    for c in cache_candidates + extra_dirs:
        if not c.is_dir():
            continue
        rp = c.resolve()
        if rp in visited_real:
            continue
        visited_real.add(rp)
        scan_dir(rp, is_repo=False)

    found.sort(key=lambda t: (t[0], t[1], t[3]))
    return found


def map_symbol_to_syscall(abi: str, raw_sym: str, policy: AbiPolicy) -> str | None:
    sym = raw_sym.split("@", 1)[0]
    if not sym or sym == "syscall" or sym in BIONIC_USERSPACE_ONLY_SYMS:
        return None
    abi_map = BIONIC_WRAPPER_TO_SYSCALL.get(abi, {})
    if sym in abi_map:
        return abi_map[sym]
    common_map = BIONIC_WRAPPER_TO_SYSCALL["common"]
    if sym in common_map:
        return common_map[sym]
    if sym in policy.name_to_nr:
        return sym
    return None


def parse_objdump_insn(line: str) -> tuple[str, str, str] | None:
    """Parse an `llvm-objdump -d` instruction line into `(addr, mnemonic, operands)`."""
    parts = line.split("\t")
    if len(parts) < 2:
        return None
    addr_part = parts[0].strip()
    if ":" not in addr_part:
        return None
    addr = addr_part.split(":", 1)[0].strip()
    mnemonic = parts[1].strip()
    if not mnemonic:
        return None
    operands = "\t".join(parts[2:]).strip() if len(parts) >= 3 else ""
    return addr, mnemonic, operands


def resolve_arm64_syscall_nr(window: list[tuple[str, str]]) -> int | None:
    """Resolve `w0`/`x0` syscall number immediately preceding `bl <syscall@plt>`."""
    target_regs = {"w0", "x0"}
    # Walk backward from the instruction immediately before `bl <syscall@plt>`.
    for op, operands in reversed(window):
        # Strip trailing comment (`// ...`)
        op_code = operands.split("//", 1)[0].strip()
        # Stop at another call or return boundary.
        if op in ("bl", "blr", "ret"):
            return None
        ops = [o.strip() for o in op_code.split(",")]
        if not ops:
            continue
        dst = ops[0]
        if dst not in target_regs:
            continue
        if op in ("mov", "movz"):
            if len(ops) >= 2:
                src = ops[1]
                if src.startswith("#"):
                    try:
                        return int(src[1:], 0)
                    except ValueError:
                        return None
                if src in ("wzr", "xzr"):
                    return 0
                if re.fullmatch(r"[wx]\d+", src):
                    num = src[1:]
                    target_regs = {f"w{num}", f"x{num}"}
                    continue
        if op == "orr" and len(ops) >= 3 and ops[1] in ("wzr", "xzr") and ops[2].startswith("#"):
            try:
                return int(ops[2][1:], 0)
            except ValueError:
                return None
        return None
    return None


def resolve_x86_64_syscall_nr(window: list[tuple[str, str]]) -> int | None:
    """Resolve `%edi`/`%rdi` syscall number immediately preceding `callq <syscall@plt>`."""
    target_regs = {"%edi", "%rdi"}
    for idx in range(len(window) - 1, -1, -1):
        op, operands = window[idx]
        op_code = operands.split("#", 1)[0].strip()
        if op in ("call", "callq", "ret", "retq"):
            return None
        # Size-optimized `-Oz` idiom: `pushq $imm; popq %rdi`.
        if op in ("pop", "popq") and op_code in target_regs:
            if idx > 0:
                prev_op, prev_operands = window[idx - 1]
                prev_code = prev_operands.split("#", 1)[0].strip()
                if prev_op in ("push", "pushq") and prev_code.startswith("$"):
                    try:
                        return int(prev_code[1:], 0)
                    except ValueError:
                        return None
            return None
        ops = [o.strip() for o in op_code.split(",")]
        if len(ops) < 2:
            continue
        src, dst = ops[0], ops[1]
        if dst not in target_regs:
            continue
        if op in ("mov", "movl", "movq", "movabsq"):
            if src.startswith("$"):
                try:
                    return int(src[1:], 0)
                except ValueError:
                    return None
            if src.startswith("%"):
                # Map 32-bit/64-bit register aliases (e.g., %eax/%rax, %r12d/%r12).
                base = src.lstrip("%")
                if base.startswith("e") and len(base) == 3:
                    target_regs = {f"%{base}", f"%r{base[1:]}"}
                elif base.startswith("r") and base.endswith("d"):
                    target_regs = {f"%{base}", f"%{base[:-1]}"}
                elif base.startswith("r") and len(base) == 3 and base[1:].isalpha():
                    target_regs = {f"%{base}", f"%e{base[1:]}"}
                else:
                    target_regs = {f"%{base}", f"%{base}d"}
                continue
        if op in ("xor", "xorl", "xorq") and src == dst:
            return 0
        return None
    return None


def analyze_binary(
    abi: str,
    lib_name: str,
    path: Path,
    display_source: str,
    policy: AbiPolicy,
    llvm_bin: Path,
) -> BinaryFinding:
    finding = BinaryFinding(abi=abi, lib_name=lib_name, source_path=display_source)

    # 1. Dynamic undefined symbols via llvm-nm.
    nm = subprocess.run(
        [str(llvm_bin / "llvm-nm"), "-D", "-u", "--just-symbol-name", str(path)],
        capture_output=True,
        text=True,
        check=False,
    )
    imports_syscall = False
    for line in nm.stdout.splitlines():
        raw_sym = line.strip()
        if not raw_sym:
            continue
        base = raw_sym.split("@", 1)[0]
        if base == "syscall":
            imports_syscall = True
            continue
        sc_name = map_symbol_to_syscall(abi, raw_sym, policy)
        if sc_name is None:
            continue
        nr = policy.name_to_nr.get(sc_name)
        if nr is None:
            continue
        tier = policy.classify_nr(nr)
        label = f"{base}->{sc_name}({nr})" if base != sc_name else f"{sc_name}({nr})"
        if tier == "ALLOW":
            finding.allow_imports.add(label)
        elif tier == "ENOSYS_FALLBACK":
            finding.enosys_imports.add(label)
        else:
            finding.hard_deny_imports.add(label)

    # 2 & 3. Disassembly scan on arm64-v8a and x86_64 for `syscall(NR, ...)` and raw inline traps.
    if abi not in ("arm64-v8a", "x86_64"):
        return finding

    obj = subprocess.run(
        [str(llvm_bin / "llvm-objdump"), "-d", str(path)],
        capture_output=True,
        text=True,
        check=False,
    )
    is_exempt_raw = lib_name in RAW_SYSCALL_EXEMPT_LIBS
    window: list[tuple[str, str]] = []
    cur_func = "<unknown>"

    syscall_target_re = re.compile(r"<syscall(?:@plt)?>")

    for line in obj.stdout.splitlines():
        if line and not line[0].isspace() and line.endswith(":"):
            # Function header: `00000000001234 <func_name>:`
            m = re.search(r"<([^>]+)>:", line)
            cur_func = m.group(1) if m else line.rstrip(":")
            window.clear()
            continue

        parsed = parse_objdump_insn(line)
        if parsed is None:
            continue
        addr, mnemonic, operands = parsed
        insn = f"{mnemonic} {operands}".strip()

        # Check raw inline syscall instruction outside exempt libs.
        if not is_exempt_raw:
            if abi == "arm64-v8a" and mnemonic == "svc":
                finding.raw_syscall_insns.append((f"{cur_func}@{addr}", insn))
            elif abi == "x86_64" and mnemonic == "syscall":
                finding.raw_syscall_insns.append((f"{cur_func}@{addr}", insn))

        # Check `syscall(NR, ...)` call site.
        if imports_syscall and syscall_target_re.search(operands):
            if abi == "arm64-v8a" and mnemonic in ("bl", "b"):
                nr = resolve_arm64_syscall_nr(window)
                site = f"{cur_func}@{addr}"
                if nr is None:
                    finding.syscall_sites_unresolved.append((site, insn))
                else:
                    tier = policy.classify_nr(nr)
                    entry = (site, nr, policy.nr_name(nr))
                    if tier == "ALLOW":
                        finding.syscall_sites_allow.append(entry)
                    elif tier == "ENOSYS_FALLBACK":
                        finding.syscall_sites_enosys.append(entry)
                    else:
                        finding.syscall_sites_hard.append(entry)
            elif abi == "x86_64" and mnemonic in ("call", "callq", "jmp", "jmpq"):
                nr = resolve_x86_64_syscall_nr(window)
                site = f"{cur_func}@{addr}"
                if nr is None:
                    finding.syscall_sites_unresolved.append((site, insn))
                else:
                    tier = policy.classify_nr(nr)
                    entry = (site, nr, policy.nr_name(nr))
                    if tier == "ALLOW":
                        finding.syscall_sites_allow.append(entry)
                    elif tier == "ENOSYS_FALLBACK":
                        finding.syscall_sites_enosys.append(entry)
                    else:
                        finding.syscall_sites_hard.append(entry)

        window.append((mnemonic, operands))
        if len(window) > 32:
            window.pop(0)

    return finding


def main() -> int:
    ap = argparse.ArgumentParser(description="Static ELF verifier for :library:seccomp.")
    ap.add_argument("--ndk", help="Explicit Android NDK directory path.")
    ap.add_argument(
        "--extra-dir",
        action="append",
        default=[],
        help="Additional directory to scan for .so/.aar/.apk files.",
    )
    ap.add_argument("--verbose", action="store_true", help="Print per-library ENOSYS-fallback details.")
    args = ap.parse_args()

    repo_root = Path(__file__).resolve().parent.parent
    llvm_bin, sysroot_inc = find_ndk_llvm_bin(args.ndk)
    policies = load_policies(repo_root, sysroot_inc)

    print("=== Modern-Apps :library:seccomp Static ELF Binary Verifier ===")
    for abi in ABIS:
        p = policies[abi]
        print(
            f"Policy [{abi}]: {len(p.allow_nrs)} BASE_ALLOW, "
            f"+{len(p.net_socket_nrs)} NET_SOCKETS, "
            f"{len(p.hard_deny_nrs)} HARD_DENY, "
            "other unlisted -> ENOSYS"
        )

    with tempfile.TemporaryDirectory(prefix="seccomp-verify-") as td:
        so_entries = collect_so_files(
            repo_root,
            [Path(d) for d in args.extra_dir],
            Path(td),
        )
        if not so_entries:
            print("ERROR: No .so binaries found to verify.")
            return 1

        max_workers = min(32, os.cpu_count() or 8)
        findings: list[BinaryFinding] = []
        with concurrent.futures.ThreadPoolExecutor(max_workers=max_workers) as pool:
            futs = [
                pool.submit(analyze_binary, abi, lib_name, path, disp, policies[abi], llvm_bin)
                for abi, lib_name, path, disp in so_entries
            ]
            for fut in concurrent.futures.as_completed(futs):
                findings.append(fut.result())

    findings.sort(key=lambda f: (f.abi, f.lib_name, f.source_path))

    total_hard_imports = 0
    total_hard_sites = 0
    total_unresolved_sites = 0
    total_raw_insns = 0

    print("")
    for abi in ABIS:
        abi_findings = [f for f in findings if f.abi == abi]
        unique_names = sorted({f.lib_name for f in abi_findings})
        allow_imp = sum(len(f.allow_imports) for f in abi_findings)
        enosys_imp = sorted({f"{f.lib_name}:{s}" for f in abi_findings for s in f.enosys_imports})
        hard_imp = sorted({f"{f.lib_name}:{s}" for f in abi_findings for s in f.hard_deny_imports})
        sc_allow = sum(len(f.syscall_sites_allow) for f in abi_findings)
        sc_enosys = [
            f"{f.lib_name}:{site}={name}({nr})"
            for f in abi_findings
            for site, nr, name in f.syscall_sites_enosys
        ]
        sc_hard = [
            f"{f.lib_name}:{site}={name}({nr})"
            for f in abi_findings
            for site, nr, name in f.syscall_sites_hard
        ]
        sc_unres = [
            f"{f.lib_name}:{site} [{insn}]"
            for f in abi_findings
            for site, insn in f.syscall_sites_unresolved
        ]
        raw_insns = [
            f"{f.lib_name}:{site} [{insn}]"
            for f in abi_findings
            for site, insn in f.raw_syscall_insns
        ]

        total_hard_imports += len(hard_imp)
        total_hard_sites += len(sc_hard)
        total_unresolved_sites += len(sc_unres)
        total_raw_insns += len(raw_insns)

        print(f"--- ABI: {abi} ({len(abi_findings)} binaries, {len(unique_names)} unique .so names) ---")
        print(
            f"  libc imports:     {allow_imp} ALLOW, {len(enosys_imp)} ENOSYS_FALLBACK(unlisted), "
            f"{len(hard_imp)} HARD_DENY"
        )
        if abi in ("arm64-v8a", "x86_64"):
            print(
                f"  syscall() sites:  {sc_allow} ALLOW, {len(sc_enosys)} ENOSYS_FALLBACK(unlisted), "
                f"{len(sc_hard)} HARD_DENY, {len(sc_unres)} UNRESOLVED"
            )
            print(f"  raw svc/syscall:  {len(raw_insns)} (outside libma_seccomp.so)")
        if enosys_imp:
            print(f"  enosys-fallback imports: {', '.join(enosys_imp)}")
        if sc_enosys:
            print(f"  enosys-fallback sites:   {', '.join(sc_enosys)}")
        if hard_imp:
            print("  FAIL hard-deny imports:")
            for item in hard_imp:
                print(f"    - {item}")
        if sc_hard:
            print("  FAIL hard-deny syscall() sites:")
            for item in sc_hard:
                print(f"    - {item}")
        if sc_unres:
            print("  FAIL unresolved syscall() sites:")
            for item in sc_unres:
                print(f"    - {item}")
        if raw_insns:
            print("  FAIL raw inline svc/syscall instructions:")
            for item in raw_insns:
                print(f"    - {item}")

    print("")
    if (
        total_hard_imports == 0
        and total_hard_sites == 0
        and total_unresolved_sites == 0
        and total_raw_insns == 0
    ):
        print(
            f"PASS: All {len(findings)} ELF binaries across {', '.join(ABIS)} have "
            "0 hard-denied imports, 0 hard-denied/unresolved syscall() sites, and "
            "0 raw inline syscall instructions."
        )
        return 0

    print(
        f"FAIL: hard_imports={total_hard_imports}, hard_syscall_sites={total_hard_sites}, "
        f"unresolved_syscall_sites={total_unresolved_sites}, raw_inline_syscalls={total_raw_insns}"
    )
    return 1


if __name__ == "__main__":
    raise SystemExit(main())
