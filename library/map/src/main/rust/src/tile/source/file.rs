//! A [`RangeReader`] over a local file: the pushed on-device `.mamaps` archive.
//!
//! When a full archive has been placed on the device — the app's external files dir —
//! range reads go straight to the open file via positional `pread64`
//! ([`std::os::unix::fs::FileExt::read_at`]). There is no network, no HTTP header fetch
//! and no range cache: the file *is* the source of truth, so none of the
//! republished-under-a-stable-name machinery the caching reader needs applies. When no
//! such file exists the worker keeps using the URL-backed
//! [`CachingRangeReader`](super::CachingRangeReader) unchanged.
//!
//! Positional reads keep the reader 100% safe Rust and immune to `SIGBUS` if the
//! underlying file is concurrently truncated or replaced while open, while still letting
//! the OS page cache serve repeated leaf-directory reads from RAM without holding a
//! lock across worker threads (`read_at` does not mutate the file cursor).

use std::fs::File;
use std::io::ErrorKind;
use std::os::unix::fs::FileExt;
use std::path::{Path, PathBuf};
use tilecodec::proto::{err, Error, Result};
use tilecodec::stream::RangeReader;

/// An archive read directly from an open file via stateless positional reads (`pread64`).
///
/// Holds the open [`File`] (plus the path for error messages). [`FileExt::read_at`] does
/// not touch the shared seek offset, so sharing one reader across worker threads needs no
/// lock, and [`File`] is `Send + Sync`.
pub struct FileRangeReader {
    file: File,
    path: PathBuf,
}

impl FileRangeReader {
    /// Open the local archive file read-only up front, returning an error the worker can
    /// log if it cannot be opened or is not a regular file. An empty regular file opens
    /// cleanly and answers every range read as past-the-end.
    pub fn open(path: impl Into<PathBuf>) -> Result<FileRangeReader> {
        let path = path.into();
        let file =
            File::open(&path).map_err(|e| Error(format!("cannot open {}: {e}", path.display())))?;
        let meta =
            file.metadata().map_err(|e| Error(format!("cannot stat {}: {e}", path.display())))?;
        if !meta.is_file() {
            return err(format!("{} is not a regular file", path.display()));
        }
        Ok(FileRangeReader { file, path })
    }

    /// Whether `path` names an existing file, so the worker can decide up front whether
    /// to take the local path at all.
    pub fn exists(path: impl AsRef<Path>) -> bool {
        path.as_ref().is_file()
    }
}

impl RangeReader for FileRangeReader {
    /// Serve the range via `FileExt::read_at`, looping until `length` bytes are filled or
    /// EOF is reached. A range past the end comes back short rather than failing, as the
    /// trait's contract requires and as an HTTP server would answer it.
    fn read(&self, offset: u64, length: u32) -> Result<Vec<u8>> {
        if length == 0 {
            return Ok(Vec::new());
        }
        if offset.checked_add(u64::from(length)).is_none() {
            return err(format!("read offset overflow reading {}", self.path.display()));
        }
        let mut buf = vec![0u8; length as usize];
        let mut total = 0usize;
        while total < buf.len() {
            let Some(pos) = offset.checked_add(total as u64) else {
                return err(format!("read offset overflow reading {}", self.path.display()));
            };
            let Some(dst) = buf.get_mut(total..) else {
                return err(format!("read range out of bounds for {}", self.path.display()));
            };
            match self.file.read_at(dst, pos) {
                Ok(0) => break,
                Ok(n) => total += n,
                Err(e) if e.kind() == ErrorKind::Interrupted => continue,
                Err(e) => {
                    return err(format!("cannot read {} at {pos}: {e}", self.path.display()));
                }
            }
        }
        buf.truncate(total);
        Ok(buf)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn temp_file(name: &str, bytes: &[u8]) -> PathBuf {
        let path =
            std::env::temp_dir().join(format!("filerangereader-{name}-{}", std::process::id()));
        std::fs::write(&path, bytes).expect("write temp file");
        path
    }

    #[test]
    fn reads_an_exact_range() {
        let path = temp_file("exact", &[0, 1, 2, 3, 4, 5, 6, 7, 8, 9]);
        let reader = FileRangeReader::open(&path).expect("open");
        assert_eq!(reader.read(2, 4).expect("read"), vec![2, 3, 4, 5]);
        let _ = std::fs::remove_file(&path);
    }

    #[test]
    fn a_range_past_the_end_comes_back_short() {
        let path = temp_file("short", &[1, 2, 3, 4]);
        let reader = FileRangeReader::open(&path).expect("open");
        // Asking for eight bytes of a four-byte file returns the two that exist.
        assert_eq!(reader.read(2, 8).expect("read"), vec![3, 4]);
        // Entirely past the end is empty, not an error.
        assert!(reader.read(10, 4).expect("read").is_empty());
        let _ = std::fs::remove_file(&path);
    }

    #[test]
    fn a_zero_length_read_is_empty() {
        let path = temp_file("zero", &[1, 2, 3]);
        let reader = FileRangeReader::open(&path).expect("open");
        assert!(reader.read(0, 0).expect("read").is_empty());
        let _ = std::fs::remove_file(&path);
    }

    #[test]
    fn an_empty_file_reads_as_empty() {
        let path = temp_file("empty", &[]);
        let reader = FileRangeReader::open(&path).expect("open");
        assert!(reader.read(0, 16).expect("read").is_empty());
        let _ = std::fs::remove_file(&path);
    }

    #[test]
    fn external_truncation_returns_short_read() {
        let path = temp_file("truncate", &[10, 20, 30, 40, 50, 60, 70, 80]);
        let reader = FileRangeReader::open(&path).expect("open");
        std::fs::OpenOptions::new().write(true).open(&path).expect("open rw").set_len(2).unwrap();
        assert_eq!(reader.read(0, 8).expect("short read after truncate"), vec![10, 20]);
        assert!(reader.read(4, 4).expect("eof read after truncate").is_empty());
        let _ = std::fs::remove_file(&path);
    }

    #[test]
    fn offset_overflow_is_refused() {
        let path = temp_file("overflow", &[1, 2, 3, 4]);
        let reader = FileRangeReader::open(&path).expect("open");
        assert!(reader.read(u64::MAX, 4).is_err());
        let _ = std::fs::remove_file(&path);
    }

    #[test]
    fn exists_reports_presence() {
        let path = temp_file("exists", &[0]);
        assert!(FileRangeReader::exists(&path));
        let _ = std::fs::remove_file(&path);
        assert!(!FileRangeReader::exists(&path));
    }
}
