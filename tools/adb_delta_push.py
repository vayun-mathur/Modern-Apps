#!/usr/bin/env python3
"""ZIP-entry delta and 1-shot streamed installer for ./install over ADB.

Subcommands:
  probe-all     Batch-probe on-device base.apk path/size/SHA-256 (for skip-unchanged)
                AND fetch ZIP Central Directory tails for changed APKs >= min_delta_bytes
                in ONE single gzip-compressed `adb exec-out` call.
  probe-cds     Legacy standalone CD-tail batch probe (kept for compatibility).
  delta-install Reconstruct an already-installed APK on-device from unchanged ZIP
                entries (>= 32 KiB) + gzipped literals (and optional embedded .idsig),
                verify exact SHA-256, and commit `pm install` in ONE `adb shell` call.
  stream-install Stream APK (+ optional .idsig) via tar | gzip -1 and commit `pm install`
                in ONE `adb shell` call for non-delta APKs.
  self-test     Offline bit-exact reconstruction verification on a local APK.

Exit codes for `delta-install`:
  0 = reconstructed, SHA-256 verified, and `pm install-commit` printed Success
  3 = delta not applicable (<20% savings, CD unavailable, or SHA mismatch) ->
      caller should fall back to `stream-install` / `adb push`
  1 = install/transport failure
"""

import gzip
import hashlib
import io
import os
import shlex
import struct
import subprocess
import sys
import tarfile

EOCD_SIG = b"PK\x05\x06"
CD_SIG = b"PK\x01\x02"
LFH_SIG = b"PK\x03\x04"

TAIL_READ_BYTES = 524_288  # 512 KiB covers every APK's EOCD + Central Directory
MIN_COPY_ENTRY_BYTES = 32_768  # 32 KiB catches medium libs/assets while keeping dd ops small
MIN_SAVINGS_RATIO = 0.20


def parse_cd_entries(
    tail_bytes: bytes, total_size: int
) -> dict[tuple[str, int, int, int], tuple[int, int]] | None:
    """Parse ZIP Central Directory from the trailing bytes of an APK.

    Returns {(filename, crc32, comp_size, method): (local_header_offset, fname_len)}
    or None if the tail does not contain the full Central Directory.
    """
    eocd_pos = tail_bytes.rfind(EOCD_SIG)
    if eocd_pos < 0 or eocd_pos + 22 > len(tail_bytes):
        return None
    _, _, _, _, cd_size, cd_offset, _ = struct.unpack_from("<HHHHIIH", tail_bytes, eocd_pos + 4)
    tail_start = total_size - len(tail_bytes)
    if cd_offset < tail_start or cd_offset + cd_size > total_size:
        return None
    pos = cd_offset - tail_start
    end = pos + cd_size
    entries: dict[tuple[str, int, int, int], tuple[int, int]] = {}
    while pos + 46 <= end:
        if tail_bytes[pos : pos + 4] != CD_SIG:
            return None
        (
            _ver_made,
            _ver_need,
            _flags,
            method,
            _mtime,
            _mdate,
            crc32,
            comp_size,
            _uncomp_size,
            fname_len,
            extra_len,
            comment_len,
            _disk,
            _iattr,
            _eattr,
            lh_off,
        ) = struct.unpack_from("<HHHHHHIIIHHHHHII", tail_bytes, pos + 4)
        fname_start = pos + 46
        fname_end = fname_start + fname_len
        if fname_end > end:
            return None
        fname = tail_bytes[fname_start:fname_end].decode("utf-8", "surrogateescape")
        key = (fname, crc32, comp_size, method)
        if key not in entries:
            entries[key] = (lh_off, fname_len)
        pos = fname_end + extra_len + comment_len
    return entries


def parse_local_apk_entries(apk_path: str) -> list[tuple[str, int, int, int, int, int]]:
    """Return [(fname, crc32, comp_size, method, data_start, data_end)] sorted by data_start."""
    size = os.path.getsize(apk_path)
    with open(apk_path, "rb") as f:
        tail_len = min(size, max(TAIL_READ_BYTES, 2 * 1024 * 1024))
        f.seek(size - tail_len)
        tail = f.read(tail_len)
        cd = parse_cd_entries(tail, size)
        if not cd:
            return []
        out = []
        for (fname, crc32, comp_size, method), (lh_off, _fname_len) in cd.items():
            if comp_size < MIN_COPY_ENTRY_BYTES:
                continue
            f.seek(lh_off)
            hdr = f.read(30)
            if len(hdr) < 30 or hdr[:4] != LFH_SIG:
                continue
            lh_fname_len, lh_extra_len = struct.unpack_from("<HH", hdr, 26)
            data_start = lh_off + 30 + lh_fname_len + lh_extra_len
            data_end = data_start + comp_size
            if data_end <= size:
                out.append((fname, crc32, comp_size, method, data_start, data_end))
        out.sort(key=lambda x: x[4])
        return out


def build_delta_plan(
    local_apk: str,
    old_cd: dict[tuple[str, int, int, int], tuple[int, int]],
    embed_idsig_bytes: bytes = b"",
) -> tuple[list[tuple], bytes, int, int] | None:
    """Build reconstruction ops + gzipped literal bytes.

    If embed_idsig_bytes is non-empty, those bytes are prepended at offset 0 of the
    uncompressed literal stream and all literal ("L") op offsets are shifted past them.

    Returns (ops, lit_gz_bytes, total_size, saved_bytes) or None if savings < threshold.
    Ops are:
      ("L", lit_offset, length)
      ("C", old_lh_off, old_fname_len, comp_size)
    """
    total_size = os.path.getsize(local_apk)
    local_entries = parse_local_apk_entries(local_apk)
    matched: list[tuple[int, int, int, int, int]] = []
    cursor = 0
    saved = 0
    for fname, crc32, comp_size, method, d_start, d_end in local_entries:
        if d_start < cursor:
            continue  # defensive: skip overlapping spans
        hit = old_cd.get((fname, crc32, comp_size, method))
        if hit is not None:
            old_lh_off, old_fname_len = hit
            matched.append((d_start, d_end, old_lh_off, old_fname_len, comp_size))
            cursor = d_end
            saved += comp_size
    if saved < total_size * MIN_SAVINGS_RATIO:
        return None

    ops: list[tuple] = []
    lit_chunks: list[bytes] = []
    lit_off = 0
    if embed_idsig_bytes:
        lit_chunks.append(embed_idsig_bytes)
        lit_off = len(embed_idsig_bytes)
    pos = 0
    with open(local_apk, "rb") as f:
        for new_start, new_end, old_lh_off, old_fname_len, comp_size in matched:
            if new_start > pos:
                llen = new_start - pos
                f.seek(pos)
                lit_chunks.append(f.read(llen))
                ops.append(("L", lit_off, llen))
                lit_off += llen
            ops.append(("C", old_lh_off, old_fname_len, comp_size))
            pos = new_end
        if pos < total_size:
            llen = total_size - pos
            f.seek(pos)
            lit_chunks.append(f.read(llen))
            ops.append(("L", lit_off, llen))
            lit_off += llen

    lit_gz = gzip.compress(b"".join(lit_chunks), compresslevel=4)
    if len(lit_gz) >= total_size * 0.85:
        return None
    return ops, lit_gz, total_size, saved


def pm_create_snippet(dexopt_filter: str) -> str:
    """Build shell snippet creating a `pm install` session with optional dexopt filter."""
    flt = dexopt_filter.strip()
    if flt and flt not in ("default", "none"):
        q_flt = shlex.quote(flt)
        return (
            f"s=$(pm install-create -r --dexopt-compiler-filter {q_flt} 2>/dev/null | sed -nE 's/.*\\[([0-9]+)\\].*/\\1/p'); "
            "[ -n \"$s\" ] || s=$(pm install-create -r | sed -nE 's/.*\\[([0-9]+)\\].*/\\1/p')"
        )
    return "s=$(pm install-create -r | sed -nE 's/.*\\[([0-9]+)\\].*/\\1/p')"


def cmd_probe_all(argv: list[str]) -> int:
    """Collapse SKIPCHK + CD-tail probe into one gzip-compressed `adb exec-out` call.

    Each specs_file line is `<pkg>|<want_size>|<want_sha_or_empty>`. When
    `want_size` is `-1` (used for pre-build background overlap on small
    batches), the device unconditionally hashes base.apk and fetches its CD
    tail if on-device size >= min_delta_bytes so post-build probing costs 0s.
    """
    if len(argv) != 6:
        print(
            "usage: probe-all <adb_bin> <serial> <out_dir> <specs_file> <min_delta_bytes> <want_delta>",
            file=sys.stderr,
        )
        return 2
    adb_bin, serial, out_dir, specs_file, min_delta_s, want_delta_s = argv
    min_delta = int(min_delta_s)
    want_delta = 1 if want_delta_s == "1" else 0
    os.makedirs(out_dir, exist_ok=True)

    spec_tokens: list[str] = []
    seen_pkgs: set[str] = set()
    with open(specs_file, "r", encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if not line:
                continue
            parts = line.split("|")
            if len(parts) >= 2:
                pkg = parts[0]
                if pkg in seen_pkgs:
                    continue
                seen_pkgs.add(pkg)
                want_sz = parts[1]
                want_sha = parts[2].lower() if len(parts) >= 3 else ""
                # Use ':' delimiter inside the shell loop (Android mksh treats unescaped
                # '|' inside ${var%%|*} as extglob alternation, matching the whole string).
                spec_tokens.append(shlex.quote(f"{pkg}:{want_sz}:{want_sha}"))
    if not spec_tokens:
        open(os.path.join(out_dir, "skipchk.txt"), "w", encoding="utf-8").close()
        return 0

    remote_cmd = (
        f"( for spec in {' '.join(spec_tokens)}; do "
        "p=${spec%%:*}; rest=${spec#*:}; want=${rest%%:*}; wsha=${rest#*:}; "
        'paths=$(pm path "$p" 2>/dev/null); '
        'cnt=$(printf "%s\\n" "$paths" | grep -c "^package:"); '
        'if [ "$cnt" = "1" ]; then '
        'f=$(printf "%s" "${paths#package:}" | tr -d "\\r\\n"); '
        'sz=$(stat -c %s "$f" 2>/dev/null); sha=; '
        'if [ "$want" = "-1" ] || [ "$sz" = "$want" ]; then sha=$(sha256sum "$f" 2>/dev/null | cut -d" " -f1); fi; '
        'printf "SKIPCHK|%s|%s|%s|%s\\n" "$p" "$sz" "$sha" "$f"; '
        f'if [ "{want_delta}" = "1" ] && [ -n "$sz" ] && [ "$sz" -gt 0 ] && [ -r "$f" ] && ( [ "$want" = "-1" ] && [ "$sz" -ge "{min_delta}" ] || [ "$want" -ge "{min_delta}" ] ); then '
        'if [ -z "$wsha" ] || [ "$sha" != "$wsha" ]; then '
        f'if [ "$sz" -gt {TAIL_READ_BYTES} ]; then tlen={TAIL_READ_BYTES}; skip=$((sz - {TAIL_READ_BYTES})); else tlen=$sz; skip=0; fi; '
        'printf "CDHDR|%s|%s|%s\\n" "$p" "$sz" "$tlen"; '
        'dd if="$f" bs=1048576 iflag=skip_bytes,count_bytes skip=$skip count=$tlen 2>/dev/null; '
        "fi; fi; "
        'else printf "SKIPCHK|%s|||\\n" "$p"; fi; '
        "done ) | gzip -1"
    )

    try:
        proc = subprocess.run(
            [adb_bin, "-s", serial, "exec-out", remote_cmd],
            capture_output=True,
            timeout=90,
        )
    except subprocess.TimeoutExpired:
        return 1
    if proc.returncode != 0 or not proc.stdout:
        return 1
    try:
        raw = gzip.decompress(proc.stdout)
    except OSError:
        return 1

    skip_lines: list[str] = []
    cd_count = 0
    idx = 0
    n = len(raw)
    while idx < n:
        nl = raw.find(b"\n", idx)
        if nl < 0:
            line_bytes = raw[idx:]
            idx = n
        else:
            line_bytes = raw[idx:nl]
            idx = nl + 1
        line_str = line_bytes.decode("utf-8", "replace")
        if line_str.startswith("SKIPCHK|"):
            skip_lines.append(line_str)
        elif line_str.startswith("CDHDR|"):
            parts = line_str.split("|", 3)
            if len(parts) != 4:
                break
            _, pkg, sz_s, tlen_s = parts
            tlen = int(tlen_s)
            if idx + tlen > n:
                break
            tail = raw[idx : idx + tlen]
            idx += tlen
            with open(os.path.join(out_dir, f"{pkg}.cd"), "wb") as out_f:
                out_f.write(f"{sz_s}\n".encode("ascii"))
                out_f.write(tail)
            cd_count += 1
        else:
            continue

    with open(os.path.join(out_dir, "skipchk.txt"), "w", encoding="utf-8") as sf:
        for sl in skip_lines:
            sf.write(sl + "\n")
    print(f"PROBE_OK|{len(skip_lines)}|{cd_count}")
    return 0


def cmd_probe_cds(argv: list[str]) -> int:
    """Batch-fetch ZIP Central Directory tails for large installed APKs in 1 adb call."""
    if len(argv) != 4:
        print("usage: probe-cds <adb_bin> <serial> <out_dir> <specs_file>", file=sys.stderr)
        return 2
    adb_bin, serial, out_dir, specs_file = argv
    os.makedirs(out_dir, exist_ok=True)
    specs = []
    with open(specs_file, "r", encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if not line:
                continue
            parts = line.split("|")
            if len(parts) == 3:
                specs.append((parts[0], parts[1], int(parts[2])))
    if not specs:
        return 0

    parts = []
    for pkg, dev_path, sz in specs:
        tlen = min(sz, TAIL_READ_BYTES)
        skip = sz - tlen
        q_path = shlex.quote(dev_path)
        parts.append(
            f"if [ -r {q_path} ]; then "
            f"printf 'CDHDR|{pkg}|{sz}|{tlen}\\n'; "
            f"dd if={q_path} bs=1048576 iflag=skip_bytes,count_bytes skip={skip} count={tlen} 2>/dev/null; "
            f"fi"
        )
    remote_cmd = "( " + "; ".join(parts) + " ) | gzip -1"
    try:
        proc = subprocess.run(
            [adb_bin, "-s", serial, "exec-out", "sh", "-c", remote_cmd],
            capture_output=True,
            timeout=60,
        )
    except subprocess.TimeoutExpired:
        return 1
    if proc.returncode != 0 or not proc.stdout:
        return 1
    try:
        raw = gzip.decompress(proc.stdout)
    except OSError:
        return 1

    idx = 0
    n = len(raw)
    while idx < n:
        nl = raw.find(b"\n", idx)
        if nl < 0:
            break
        hdr = raw[idx:nl].decode("utf-8", "replace")
        idx = nl + 1
        if not hdr.startswith("CDHDR|"):
            break
        _, pkg, sz_s, tlen_s = hdr.split("|", 3)
        tlen = int(tlen_s)
        if idx + tlen > n:
            break
        tail = raw[idx : idx + tlen]
        idx += tlen
        with open(os.path.join(out_dir, f"{pkg}.cd"), "wb") as out_f:
            out_f.write(f"{sz_s}\n".encode("ascii"))
            out_f.write(tail)
    return 0


def build_reconstruct_shell(
    ops: list[tuple],
    old_apk: str,
    device_apk: str,
    device_lit: str,
    expected_sha: str,
    apk_size: int,
    device_idsig: str,
    idsig_size: int,
    embed_idsig_len: int = 0,
) -> str:
    q_old = shlex.quote(old_apk)
    q_apk = shlex.quote(device_apk)
    q_lit = shlex.quote(device_lit)
    q_idsig = shlex.quote(device_idsig)
    cleanup_idsig = f" {q_idsig}" if embed_idsig_len > 0 and device_idsig else ""
    lines = [
        f"gzip -d > {q_lit} || {{ rm -f {q_lit}; echo 'DELTA_ERR:gunzip'; exit 3; }}",
    ]
    if embed_idsig_len > 0 and device_idsig:
        lines.append(
            f"dd if={q_lit} bs=1048576 iflag=count_bytes count={embed_idsig_len} of={q_idsig} 2>/dev/null || "
            f"{{ rm -f {q_lit} {q_idsig}; echo 'DELTA_ERR:idsig'; exit 3; }}"
        )
    lines.append("(")
    for op in ops:
        if op[0] == "L":
            _, loff, llen = op
            lines.append(
                f"  dd if={q_lit} bs=1048576 iflag=skip_bytes,count_bytes skip={loff} count={llen} 2>/dev/null || exit 1"
            )
        else:
            _, old_lh, fn_len, csz = op
            lines.append(
                f"  _ex=$(od -An -tu2 -j {old_lh + 28} -N 2 {q_old}); "
                f"dd if={q_old} bs=1048576 iflag=skip_bytes,count_bytes skip=$(({old_lh + 30 + fn_len} + _ex)) count={csz} 2>/dev/null || exit 1"
            )
    lines.append(
        f") > {q_apk} || {{ rm -f {q_lit} {q_apk}{cleanup_idsig}; echo 'DELTA_ERR:reconstruct'; exit 3; }}"
    )
    lines.append(f"rm -f {q_lit}")
    lines.append(f"_got=$(sha256sum {q_apk} 2>/dev/null | cut -d' ' -f1)")
    lines.append(
        f"if [ \"$_got\" != '{expected_sha}' ]; then rm -f {q_apk}{cleanup_idsig}; echo \"DELTA_ERR:sha:$_got\"; exit 3; fi"
    )
    lines.append(pm_create_snippet(os.environ.get("INSTALL_DEXOPT_FILTER", "skip")))
    lines.append(
        f"[ -n \"$s\" ] || {{ rm -f {q_apk}{cleanup_idsig}; echo 'Error: could not create install session'; exit 1; }}"
    )
    lines.append(
        f"pm install-write -S {apk_size} \"$s\" base.apk {q_apk} >/dev/null || "
        f"{{ pm install-abandon \"$s\" >/dev/null 2>&1; rm -f {q_apk}{cleanup_idsig}; echo 'Error: failed to stage APK'; exit 1; }}"
    )
    if idsig_size > 0 and device_idsig:
        lines.append(
            f"[ -f {q_idsig} ] && pm install-write -S {idsig_size} \"$s\" base.apk.idsig {q_idsig} >/dev/null || true"
        )
    lines.append("out=$(pm install-commit \"$s\" 2>&1)")
    lines.append(f"rm -f {q_apk}{cleanup_idsig} >/dev/null 2>&1 || true")
    lines.append("printf '%s\\n' \"$out\"")
    return "\n".join(lines)


def cmd_delta_install(argv: list[str]) -> int:
    if len(argv) not in (10, 11):
        print(
            "usage: delta-install <adb_bin> <serial> <local_apk> <pkg> <device_apk> "
            "<old_device_apk> <cd_file> <device_idsig> <idsig_size> <expected_sha> [local_idsig]",
            file=sys.stderr,
        )
        return 2
    (
        adb_bin,
        serial,
        local_apk,
        _pkg,
        device_apk,
        old_device_apk,
        cd_file,
        device_idsig,
        idsig_size_s,
        expected_sha,
    ) = argv[:10]
    local_idsig = argv[10] if len(argv) == 11 else ""
    if not os.path.isfile(cd_file):
        return 3
    with open(cd_file, "rb") as f:
        raw_cd = f.read()
    nl = raw_cd.find(b"\n")
    if nl < 0:
        return 3
    old_total_size = int(raw_cd[:nl].decode("ascii"))
    old_tail = raw_cd[nl + 1 :]
    old_cd = parse_cd_entries(old_tail, old_total_size)
    if not old_cd:
        return 3

    embed_idsig_bytes = b""
    if local_idsig and os.path.isfile(local_idsig):
        with open(local_idsig, "rb") as idf:
            embed_idsig_bytes = idf.read()

    plan = build_delta_plan(local_apk, old_cd, embed_idsig_bytes=embed_idsig_bytes)
    if plan is None:
        return 3
    ops, lit_gz, apk_size, saved_bytes = plan
    idsig_size = int(idsig_size_s) if idsig_size_s.isdigit() else len(embed_idsig_bytes)
    device_lit = f"{device_apk}.lit"
    script = build_reconstruct_shell(
        ops=ops,
        old_apk=old_device_apk,
        device_apk=device_apk,
        device_lit=device_lit,
        expected_sha=expected_sha.lower(),
        apk_size=apk_size,
        device_idsig=device_idsig,
        idsig_size=idsig_size,
        embed_idsig_len=len(embed_idsig_bytes),
    )
    timeout_s = int(os.environ.get("INSTALL_ADB_PUSH_TIMEOUT", "120")) + 60
    try:
        # Use `adb shell` (not `adb exec-in`, which discards stdout on Android) so
        # binary gzip stdin streams cleanly AND stdout/exit code return verbatim.
        proc = subprocess.run(
            [adb_bin, "-s", serial, "shell", script],
            input=lit_gz,
            capture_output=True,
            timeout=timeout_s,
        )
    except subprocess.TimeoutExpired:
        return 1
    out_txt = (proc.stdout + proc.stderr).decode("utf-8", "replace").strip()
    if proc.returncode == 3 or "DELTA_ERR:" in out_txt:
        return 3
    if any(line.strip().lower().startswith("success") for line in out_txt.splitlines()):
        wire_mb = len(lit_gz) / 1_048_576
        full_mb = apk_size / 1_048_576
        saved_mb = saved_bytes / 1_048_576
        print(f"DELTA_OK|{wire_mb:.1f}|{full_mb:.1f}|{saved_mb:.1f}")
        return 0
    print(out_txt, file=sys.stderr)
    return 1


def cmd_stream_install(argv: list[str]) -> int:
    """1-shot tar | gzip -1 | adb shell install for non-delta APKs (1 RTT instead of 3)."""
    if len(argv) not in (7, 8):
        print(
            "usage: stream-install <adb_bin> <serial> <local_apk> <pkg> <device_dir> "
            "<device_idsig> <idsig_size> [local_idsig]",
            file=sys.stderr,
        )
        return 2
    adb_bin, serial, local_apk, _pkg, device_dir, device_idsig, idsig_size_s = argv[:7]
    local_idsig = argv[7] if len(argv) == 8 else ""
    apk_size = os.path.getsize(local_apk)
    idsig_size = int(idsig_size_s) if idsig_size_s.isdigit() else 0
    embed_idsig = bool(local_idsig and os.path.isfile(local_idsig))
    if embed_idsig and idsig_size == 0:
        idsig_size = os.path.getsize(local_idsig)

    q_dir = shlex.quote(device_dir)
    q_apk = shlex.quote(f"{device_dir}/base.apk")
    idsig_path = f"{device_dir}/base.apk.idsig" if embed_idsig else device_idsig
    q_idsig = shlex.quote(idsig_path)

    lines = [
        f"rm -rf {q_dir} && mkdir -p {q_dir} && tar xzf - -C {q_dir} || {{ rm -rf {q_dir}; echo 'STREAM_ERR:untar'; exit 1; }}",
        pm_create_snippet(os.environ.get("INSTALL_DEXOPT_FILTER", "skip")),
        f"[ -n \"$s\" ] || {{ rm -rf {q_dir}; echo 'Error: could not create install session'; exit 1; }}",
        f"pm install-write -S {apk_size} \"$s\" base.apk {q_apk} >/dev/null || "
        f"{{ pm install-abandon \"$s\" >/dev/null 2>&1; rm -rf {q_dir}; echo 'Error: failed to stage APK'; exit 1; }}",
    ]
    if idsig_size > 0 and idsig_path:
        lines.append(
            f"[ -f {q_idsig} ] && pm install-write -S {idsig_size} \"$s\" base.apk.idsig {q_idsig} >/dev/null || true"
        )
    lines.append("out=$(pm install-commit \"$s\" 2>&1)")
    lines.append(f"rm -rf {q_dir} >/dev/null 2>&1 || true")
    lines.append("printf '%s\\n' \"$out\"")
    script = "\n".join(lines)

    buf = io.BytesIO()
    with gzip.GzipFile(fileobj=buf, mode="wb", compresslevel=1) as gz:
        with tarfile.open(fileobj=gz, mode="w|", format=tarfile.USTAR_FORMAT) as tf:
            tf.add(local_apk, arcname="base.apk", recursive=False)
            if embed_idsig:
                tf.add(local_idsig, arcname="base.apk.idsig", recursive=False)
    payload = buf.getvalue()
    wire_bytes = len(payload)

    timeout_s = int(os.environ.get("INSTALL_ADB_PUSH_TIMEOUT", "120")) + 60
    try:
        proc = subprocess.run(
            [adb_bin, "-s", serial, "shell", script],
            input=payload,
            capture_output=True,
            timeout=timeout_s,
        )
    except subprocess.TimeoutExpired:
        return 1
    out_txt = (proc.stdout + proc.stderr).decode("utf-8", "replace").strip()
    if any(line.strip().lower().startswith("success") for line in out_txt.splitlines()):
        wire_mb = wire_bytes / 1_048_576
        full_mb = apk_size / 1_048_576
        print(f"STREAM_OK|{wire_mb:.1f}|{full_mb:.1f}")
        return 0
    if out_txt:
        print(out_txt, file=sys.stderr)
    return 1


def cmd_self_test(argv: list[str]) -> int:
    """Offline bit-exact verification on a real APK."""
    if len(argv) != 1:
        print("usage: self-test <apk_path>", file=sys.stderr)
        return 2
    apk = argv[0]
    raw = open(apk, "rb").read()
    sz = len(raw)
    tail = raw[max(0, sz - TAIL_READ_BYTES) :]
    cd = parse_cd_entries(tail, sz)
    assert cd, "failed to parse CD"
    fake_idsig = b"FAKEIDSIG" * 16
    plan = build_delta_plan(apk, cd, embed_idsig_bytes=fake_idsig)
    assert plan is not None, "no delta plan"
    ops, lit_gz, total_size, saved_bytes = plan
    lit = gzip.decompress(lit_gz)
    assert lit[: len(fake_idsig)] == fake_idsig, "embedded idsig mismatch"
    reconstructed = bytearray()
    for op in ops:
        if op[0] == "L":
            _, loff, llen = op
            reconstructed.extend(lit[loff : loff + llen])
        else:
            _, old_lh, fn_len, csz = op
            ex = struct.unpack_from("<H", raw, old_lh + 28)[0]
            off = old_lh + 30 + fn_len + ex
            reconstructed.extend(raw[off : off + csz])
    assert len(reconstructed) == sz, f"size mismatch {len(reconstructed)} != {sz}"
    sha_orig = hashlib.sha256(raw).hexdigest()
    sha_rec = hashlib.sha256(reconstructed).hexdigest()
    assert sha_orig == sha_rec, "SHA mismatch!"
    print(
        f"SELF_TEST_OK {os.path.basename(apk)}: full={sz/1048576:.1f}MB "
        f"saved={saved_bytes/1048576:.1f}MB wire_gz={len(lit_gz)/1048576:.2f}MB "
        f"ops={len(ops)} sha={sha_rec[:12]}"
    )
    return 0


def main() -> int:
    if len(sys.argv) < 2:
        print(
            "usage: adb_delta_push.py <probe-all|probe-cds|delta-install|stream-install|self-test> ...",
            file=sys.stderr,
        )
        return 2
    sub = sys.argv[1]
    if sub == "probe-all":
        return cmd_probe_all(sys.argv[2:])
    if sub == "probe-cds":
        return cmd_probe_cds(sys.argv[2:])
    if sub == "delta-install":
        return cmd_delta_install(sys.argv[2:])
    if sub == "stream-install":
        return cmd_stream_install(sys.argv[2:])
    if sub == "self-test":
        return cmd_self_test(sys.argv[2:])
    print(f"unknown subcommand: {sub}", file=sys.stderr)
    return 2


if __name__ == "__main__":
    raise SystemExit(main())
