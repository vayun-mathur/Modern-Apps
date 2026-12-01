pub(crate) fn read_exact_at(
    file: &mut File,
    path: &Path,
    offset: u64,
    into: &mut [u8],
) -> Result<()> {
    file.seek(SeekFrom::Start(offset)).map_err(|e| scratch_error(path, "seek in", e))?;
    file.read_exact(into).map_err(|e| scratch_error(path, "read back from", e))
}

/// A positional write that never moves the shared file cursor (the appender's reads and the
/// writer's writes share one file description).
fn pwrite_all(file: &File, mut offset: u64, mut bytes: &[u8]) -> std::io::Result<()> {
    while !bytes.is_empty() {
        #[cfg(unix)]
        let n = std::os::unix::fs::FileExt::write_at(file, bytes, offset)?;
        #[cfg(windows)]
        let n = std::os::windows::fs::FileExt::seek_write(file, bytes, offset)?;
        if n == 0 {
            return Err(std::io::Error::new(
                std::io::ErrorKind::WriteZero,
                "the scratch took nothing",
            ));
        }
        bytes = &bytes[n..];
        offset += n as u64;
    }
    Ok(())
}

/// The read twin of [`pwrite_all`].
fn pread_exact(file: &File, mut offset: u64, mut into: &mut [u8]) -> std::io::Result<()> {
    while !into.is_empty() {
        #[cfg(unix)]
        let n = std::os::unix::fs::FileExt::read_at(file, into, offset)?;
        #[cfg(windows)]
        let n = std::os::windows::fs::FileExt::seek_read(file, into, offset)?;
        if n == 0 {
            return Err(std::io::Error::new(
                std::io::ErrorKind::UnexpectedEof,
                "the scratch ended early",
            ));
        }
        into = &mut into[n..];
        offset += n as u64;
    }
    Ok(())
}

pub(crate) fn scratch_error(path: &Path, doing: &str, e: std::io::Error) -> crate::proto::Error {
    crate::proto::Error(format!(
        "cannot {doing} the .mamaps body scratch file {}: {e}",
        path.display(),
    ))
}

#[cfg(test)]
mod bg_tests {
    use super::*;

    /// Bodies appended through the background writer land at the offsets `len()` promised, in
    /// order, byte for byte; dedup compares answer the same whether the body is still in memory
    /// or already in the file; and the buffered path can be mixed in.
    #[test]
    fn background_appends_write_the_same_section() {
        let mut spill = Spill::create(None, None).unwrap();
        let mut want: Vec<u8> = Vec::new();
        let mut offsets = Vec::new();
        spill.append(b"buffered-prefix").unwrap();
        want.extend_from_slice(b"buffered-prefix");
        let mut state = 0x9E37_79B9_7F4A_7C15u64;
        for i in 0..3000usize {
            state ^= state << 13;
            state ^= state >> 7;
            state ^= state << 17;
            let len = (state % 20_000) as usize + 1;
            let body: Vec<u8> = (0..len).map(|k| (k as u64 ^ state ^ i as u64) as u8).collect();
            assert_eq!(spill.len(), want.len() as u64);
            offsets.push((want.len() as u64, body.clone()));
            want.extend_from_slice(&body);
            spill.append_shared(std::sync::Arc::new(body)).unwrap();
            if i % 97 == 0 {
                // A compare against an early body (on disk by now, or still in flight) and the
                // latest one (certainly in flight); a wrong candidate must not match.
                let (at, b) = &offsets[i / 3];
                assert!(spill.matches_at(*at, b).unwrap());
                let (at, b) = offsets.last().unwrap();
                assert!(spill.matches_at(*at, b).unwrap());
                let mut wrong = b.clone();
                wrong[0] ^= 1;
                assert!(!spill.matches_at(*at, &wrong).unwrap());
            }
            if i == 1500 {
                spill.append(b"mixed").unwrap();
                want.extend_from_slice(b"mixed");
            }
        }
        // In-flight copies are released as the writer catches up, not held to the end.
        let held: usize =
            spill.bg.as_ref().map_or(0, |bg| bg.inflight.iter().map(|(_, b)| b.len()).sum());
        assert!(held < 64 << 20, "{held} bytes still held in memory");
        let mut out = Vec::new();
        spill.copy_to_vec(&mut out).unwrap();
        assert_eq!(out, want);
    }

    /// The body scratch is unlinked at creation on Unix: its directory is empty while the spill
    /// is live and written to, and reading it back still works.
    #[test]
    fn the_body_scratch_leaves_no_name_behind() {
        let dir = std::env::temp_dir().join(format!("mamaps_bodies_unlink_{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let mut spill = Spill::create(Some(&dir), None).unwrap();
        spill.append(b"abc").unwrap();
        spill.append_shared(std::sync::Arc::new(vec![7u8; 100_000])).unwrap();
        #[cfg(unix)]
        assert_eq!(std::fs::read_dir(&dir).unwrap().count(), 0, "a body scratch name was left");
        assert!(spill.matches_at(0, b"abc").unwrap());
        let mut out = Vec::new();
        spill.copy_to_vec(&mut out).unwrap();
        assert_eq!(out.len(), 100_003);
        drop(spill);
        assert_eq!(std::fs::read_dir(&dir).unwrap().count(), 0);
        std::fs::remove_dir(&dir).unwrap();
    }
}
