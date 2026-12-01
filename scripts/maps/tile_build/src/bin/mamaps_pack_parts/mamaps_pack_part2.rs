/// One stretch of the output, in file order, as the inline hash sees it.
enum Piece<'a> {
    /// Bytes this process writes itself (header, padding, transit heads, directory, footer).
    Mem(&'a [u8]),
    /// `len` bytes of the output at `off`, final once copy task `gate` has finished.
    Out { off: u64, len: u64, gate: usize },
}

/// How far the copy loop has got: tasks finished in order, and whether one failed.
#[derive(Default)]
struct Progress {
    state: std::sync::Mutex<(usize, bool)>,
    moved: std::sync::Condvar,
}

impl Progress {
    fn finish_one(&self) {
        self.state.lock().expect("progress mutex").0 += 1;
        self.moved.notify_all();
    }
    fn fail(&self) {
        self.state.lock().expect("progress mutex").1 = true;
        self.moved.notify_all();
    }
    /// Block until task `gate` has finished; `false` if the copy failed first.
    fn wait_past(&self, gate: usize) -> bool {
        let mut st = self.state.lock().expect("progress mutex");
        while st.0 <= gate && !st.1 {
            st = self.moved.wait(st).expect("progress mutex");
        }
        st.0 > gate
    }
}

/// Bytes per positional read of the output for the hash, and per double-buffered window.
const HASH_READ: u64 = 8 << 20;
const HASH_WINDOW: u64 = 256 << 20;

/// `buf.len()` bytes of `file` at `off`, without moving any shared cursor (so the reads of
/// one window can run on several threads against one handle).
fn read_exact_at(file: &std::fs::File, buf: &mut [u8], off: u64) -> std::io::Result<()> {
    #[cfg(unix)]
    {
        use std::os::unix::fs::FileExt;
        file.read_exact_at(buf, off)
    }
    #[cfg(windows)]
    {
        use std::os::windows::fs::FileExt;
        let mut done = 0;
        while done < buf.len() {
            let n = file.seek_read(&mut buf[done..], off + done as u64)?;
            if n == 0 {
                return Err(std::io::ErrorKind::UnexpectedEof.into());
            }
            done += n;
        }
        Ok(())
    }
}

/// SHA-256 over `pieces`, i.e. over the finished archive, byte for byte, while it is still
/// being written.
///
/// The output regions are read back from the output file itself (not from the sources), once
/// the copy task that fills each one has finished, so the digest is of the bytes actually in
/// the file: the reflinked tile prefix is read exactly once, here. Reads go 8 MiB at a time
/// in parallel on the crate pool, double-buffered against the (inherently serial) hash, so
/// the hash runs at the hasher's speed rather than at one thread's read+zstd-inflate speed.
/// `sha2` picks its SHA-NI backend at run time on CPUs that have it (Zen 4 does).
fn hash_pieces(pieces: &[Piece], out_path: &Path, progress: &Progress) -> Result<[u8; 32], String> {
    use rayon::prelude::*;
    use sha2::{Digest as _, Sha256};
    enum Read<'a> {
        Mem(&'a [u8]),
        Out { off: u64, len: u64, gate: usize },
    }
    // Flatten into bounded reads, then group into windows.
    let mut reads: Vec<Read> = Vec::new();
    for p in pieces {
        match *p {
            Piece::Mem(b) => reads.push(Read::Mem(b)),
            Piece::Out { off, len, gate } => {
                let mut at = 0;
                while at < len {
                    let n = (len - at).min(HASH_READ);
                    reads.push(Read::Out { off: off + at, len: n, gate });
                    at += n;
                }
            }
        }
    }
    let mut windows: Vec<std::ops::Range<usize>> = Vec::new();
    let (mut start, mut bytes) = (0usize, 0u64);
    for (i, r) in reads.iter().enumerate() {
        bytes += match r {
            Read::Mem(b) => b.len() as u64,
            Read::Out { len, .. } => *len,
        };
        if bytes >= HASH_WINDOW {
            windows.push(start..i + 1);
            start = i + 1;
            bytes = 0;
        }
    }
    if start < reads.len() {
        windows.push(start..reads.len());
    }

    let file = std::fs::File::open(out_path)
        .map_err(|e| format!("cannot read {}: {e}", out_path.display()))?;
    // One window's output reads, in order; `Mem` reads stay borrowed and need no buffer.
    let load = |w: &std::ops::Range<usize>| -> Result<Vec<Vec<u8>>, String> {
        let gate = reads[w.clone()]
            .iter()
            .filter_map(|r| match r {
                Read::Out { gate, .. } => Some(*gate),
                Read::Mem(_) => None,
            })
            .max();
        if let Some(g) = gate {
            if !progress.wait_past(g) {
                return Err("the copy failed".to_string());
            }
        }
        reads[w.clone()]
            .par_iter()
            .map(|r| match r {
                Read::Mem(_) => Ok(Vec::new()),
                Read::Out { off, len, .. } => {
                    let mut buf = vec![0u8; *len as usize];
                    read_exact_at(&file, &mut buf, *off)
                        .map_err(|e| format!("cannot read {} at {off}: {e}", out_path.display()))?;
                    Ok(buf)
                }
            })
            .collect()
    };
    let mut hasher = Sha256::new();
    tile_build::par::install(|| -> Result<(), String> {
        let mut current = match windows.first() {
            Some(w) => Some(load(w)?),
            None => None,
        };
        for (k, w) in windows.iter().enumerate() {
            let bufs = current.take().expect("window loaded");
            let next = windows.get(k + 1);
            let (_, loaded) = rayon::join(
                || {
                    for (r, b) in reads[w.clone()].iter().zip(&bufs) {
                        match r {
                            Read::Mem(m) => hasher.update(m),
                            Read::Out { .. } => hasher.update(b),
                        }
                    }
                },
                || next.map(&load),
            );
            current = loaded.transpose()?;
        }
        Ok(())
    })?;
    Ok(hasher.finalize().into())
}

/// Write the archive: tile prefix, sidecars, directory, footer, header rewrite, re-verify,
/// rename. Returns `(final length, build id, SHA-256 of the archive if asked for)`.
///
/// Every byte's position is a function of the staged lengths alone (the payloads sit
/// back-to-back from `data_end`, each 8-byte aligned), so the whole layout is computed up
/// front and each range is copied straight to its precomputed offset with
/// `copy_file_range` (see [`run_copy`]) instead of through a 1 MiB user-space buffer. The
/// output is the same file byte for byte: same bytes, same offsets, and every gap
/// (alignment padding) is written explicitly with zeros.
///
/// The tile prefix is the big one. It sits at offset 0 in both files, so its range is
/// block-aligned on both sides and a reflinking filesystem (the planet box's btrfs) shares
/// its extents rather than copying them: measured 1.24 GB in 0.06 s on California, and the
/// planet's tens of GB of tiles stop costing their size a second time on disk. Sidecars
/// land at 8-byte-aligned offsets, so they are copied (in-kernel). They are copied one at a
/// time on purpose: on this btrfs (`compress-force=zstd`) buffered writes top out near
/// 2.6 GB/s whether one thread or 64 write, to one file or to 64 separate ones (measured
/// with 64 MiB tasks), and the parallel version burned 86 CPU-seconds of lock spinning for
/// no wall-clock gain.
///
/// `build_id` runs on its own thread beside the copy: it is only needed for the footer and
/// the header, both written after the copy, and in `main` it hashes `poi_attrs.bin`. With
/// `sha256`, the same thread then hashes the archive ([`hash_pieces`]) as the copy finishes
/// each region, so the digest costs little more than the copy instead of a second full read
/// of a ~80 GB file afterwards.
fn pack_streaming_with<F>(
    tiles_path: &Path,
    validated: &Validated,
    build_id: F,
    out: &Path,
    sha256: bool,
) -> Result<(u64, u64, Option<[u8; 32]>), String>
where
    F: FnOnce() -> Result<u64, String> + Send,
{
    // Parse the tile header out of the prefix; everything else rides along. Only the 128-byte
    // header is read here -- the tile bodies are copied below.
    let mut tiles = std::fs::File::open(tiles_path)
        .map_err(|e| format!("cannot read {}: {e}", tiles_path.display()))?;
    let tiles_len =
        tiles.metadata().map_err(|e| format!("cannot stat {}: {e}", tiles_path.display()))?.len();
    let mut head = [0u8; 128];
    tiles
        .read_exact(&mut head)
        .map_err(|e| format!("cannot read {}: {e}", tiles_path.display()))?;
    drop(tiles);
    let header = Header::parse(&head).map_err(|e| format!("tile header does not parse: {e:?}"))?;
    if header.file_len != tiles_len {
        return Err(format!("tile file declares {} bytes but is {tiles_len}", header.file_len,));
    }
    let staged = &validated.staged;

    // Layout. Tile prefix is immutable: copied verbatim, then sidecars append from its end.
    let align = |at: u64| (at + ARCHIVE_ALIGN - 1) & !(ARCHIVE_ALIGN - 1);
    let mut entries = Vec::with_capacity(staged.len());
    let mut at = tiles_len;
    for s in staged {
        // Every sidecar payload starts 8-byte aligned; padding is zeroes.
        at = align(at);
        entries.push(ArchiveEntry {
            kind: s.kind,
            flags: 0,
            offset: at,
            len: s.len,
            extra: s.extra,
        });
        at += s.len;
    }
    let dir_offset = align(at);
    // Directory: count + entries + zero padding to 8.
    let mut dir = Vec::new();
    dir.extend_from_slice(&(entries.len() as u32).to_le_bytes());
    for e in &entries {
        dir.extend_from_slice(&e.serialize());
    }
    while dir.len() as u64 % ARCHIVE_ALIGN != 0 {
        dir.push(0);
    }
    let dir_len = dir.len() as u64;
    let footer_len = ArchiveFooter { dir_offset, dir_len, build_id: 0 }.serialize().len() as u64;
    let final_len = dir_offset + dir_len + footer_len;
    // Every gap before a section or the directory, `(offset, zeros)`. Fewer than 8 bytes
    // each; written by this thread and fed to the hash from the same buffers.
    let mut gaps: Vec<(u64, Vec<u8>)> = Vec::new();
    let mut prev_end = tiles_len;
    for e in &entries {
        gaps.push((prev_end, vec![0u8; (e.offset - prev_end) as usize]));
        prev_end = e.offset + e.len;
    }
    gaps.push((prev_end, vec![0u8; (dir_offset - prev_end) as usize]));

    // A source that changed since staging would shift every offset after it.
    for s in staged {
        let src_len = std::fs::metadata(&s.path)
            .map_err(|e| format!("cannot stat {}: {e}", s.path.display()))?
            .len();
        if src_len != s.file_len {
            return Err(format!(
                "{} changed under the pack (staged {} bytes, now {src_len})",
                s.path.display(),
                s.file_len,
            ));
        }
    }

    let tmp = out.with_extension("pack.tmp");
    let mut writer =
        std::fs::File::create(&tmp).map_err(|e| format!("cannot write {}: {e}", tmp.display()))?;
    // Sized up front: every write below lands at a precomputed offset.
    writer.set_len(final_len).map_err(|e| format!("cannot write {}: {e}", tmp.display()))?;

    // The payload bytes: tile prefix, then each sidecar after its head (written below).
    let mut tasks: Vec<CopyTask> =
        vec![CopyTask { src: tiles_path, src_off: 0, dst_off: 0, len: tiles_len }];
    for (s, e) in staged.iter().zip(&entries) {
        let head = s.head.len() as u64;
        tasks.push(CopyTask {
            src: &s.path,
            src_off: head,
            dst_off: e.offset + head,
            len: s.len - head,
        });
    }
    let progress = Progress::default();
    // The id (and, when asked, the archive digest) on one side thread; the copy here.
    let side = || -> Result<(u64, Option<[u8; 32]>), String> {
        let id = build_id()?;
        if !sha256 {
            return Ok((id, None));
        }
        // The final header and footer exactly as written below.
        let header_bytes = Header { file_len: final_len, build_id: id, ..header }.serialize();
        let footer_bytes = ArchiveFooter { dir_offset, dir_len, build_id: id }.serialize();
        let mut pieces: Vec<Piece> = vec![
            Piece::Mem(&header_bytes[..header_bytes.len().min(128)]),
            Piece::Out { off: 128, len: tiles_len - 128, gate: 0 },
        ];
        for (k, ((s, e), (_, gap))) in staged.iter().zip(&entries).zip(&gaps).enumerate() {
            pieces.push(Piece::Mem(gap));
            pieces.push(Piece::Mem(&s.head));
            let head = s.head.len() as u64;
            pieces.push(Piece::Out { off: e.offset + head, len: s.len - head, gate: k + 1 });
        }
        pieces.push(Piece::Mem(&gaps.last().expect("the directory gap").1));
        pieces.push(Piece::Mem(&dir));
        pieces.push(Piece::Mem(&footer_bytes));
        let digest = hash_pieces(&pieces, &tmp, &progress)?;
        Ok((id, Some(digest)))
    };
    let (copied, side) = std::thread::scope(|scope| {
        let side = scope.spawn(side);
        let copied = tasks.iter().try_for_each(|t| {
            run_copy(t, &mut writer, &tmp)?;
            progress.finish_one();
            Ok::<(), String>(())
        });
        if copied.is_err() {
            progress.fail();
        }
        (copied, side.join())
    });
    // Report a copy failure first, as the serial copy would have met it.
    copied?;
    let (build_id, digest) = side.map_err(|_| "the build-id thread panicked".to_string())??;
    // The small writes, after every copy so no copy (a whole-block reflink in particular)
    // can land on top of them: every alignment gap explicitly zeroed, each transit head (in
    // place of its source's first bytes), and the directory.
    for (offset, zeros) in &gaps {
        if !zeros.is_empty() {
            write_at(&mut writer, *offset, zeros, &tmp)?;
        }
    }
    for (s, e) in staged.iter().zip(&entries) {
        if !s.head.is_empty() {
            write_at(&mut writer, e.offset, &s.head, &tmp)?;
        }
    }
    write_at(&mut writer, dir_offset, &dir, &tmp)?;

    let footer = ArchiveFooter { dir_offset, dir_len, build_id };
    write_at(&mut writer, dir_offset + dir_len, &footer.serialize(), &tmp)?;
    // Rewrite the tile header in place: only file_len + build_id move.
    let rewritten = Header { file_len: final_len, build_id, ..header };
    let header_bytes = rewritten.serialize();
    if header_bytes.len() != 128 {
        return Err("rewritten v7 header is not 128 bytes".to_string());
    }
    write_at(&mut writer, 0, &header_bytes, &tmp)?;
    writer.flush().map_err(|e| format!("cannot write {}: {e}", tmp.display()))?;
    drop(writer);
    let written =
        std::fs::metadata(&tmp).map_err(|e| format!("cannot stat {}: {e}", tmp.display()))?.len();
    if written != final_len {
        return Err(format!("{} is {written} bytes, laid out {final_len}", tmp.display()));
    }
    // Re-verify: footer parse + full ArchiveView validation (magic, bounds,
    // alignment, overlap, build equality, per-kind counts). Streams the footer + directory
    // + the small sidecars it checks; the large payloads were length-checked above.
    verify_packed(&tmp, staged.len())?;
    std::fs::rename(&tmp, out).map_err(|e| format!("cannot write {}: {e}", out.display()))?;
    Ok((final_len, build_id, digest))
}

/// Write `<hex>  <file name>\n` -- `sha256sum`'s own format, so `sha256sum -c` run beside
/// the archive checks it -- via a temp file and a rename, so a reader never sees half a line.
fn write_sha256_file(path: &Path, archive: &Path, digest: &[u8; 32]) -> Result<(), String> {
    let name = archive
        .file_name()
        .ok_or_else(|| format!("{} has no file name", archive.display()))?
        .to_string_lossy();
    let mut line = String::with_capacity(64 + 3 + name.len());
    for b in digest {
        line.push_str(&format!("{b:02x}"));
    }
    line.push_str("  ");
    line.push_str(&name);
    line.push('\n');
    let tmp = path.with_extension("sha256.tmp");
    std::fs::write(&tmp, line).map_err(|e| format!("cannot write {}: {e}", tmp.display()))?;
    std::fs::rename(&tmp, path).map_err(|e| format!("cannot write {}: {e}", path.display()))
}
