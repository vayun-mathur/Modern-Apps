//! A read-only memory mapping of one region of a file, shared by the store and geocoder
//! readers, plus file-descriptor duplication for Android JNI `open(fd, ...)` entry points.
//!
//! Mapped pages are file-backed, so the kernel can drop them under memory pressure and re-read
//! them on demand; that is what lets both readers hold multi-gigabyte files without putting them
//! on the heap. All `unsafe` code in this crate is isolated to this single module.

#![allow(unsafe_code)]

use std::fs::File;
#[cfg(unix)]
use std::ptr::NonNull;

/// Duplicate a raw Unix file descriptor received over JNI into an owned [`File`] so the caller
/// may close its own descriptor immediately after `open` returns.
///
/// Returns `None` for negative or invalid descriptors, and unconditionally on non-Unix hosts
/// where Android asset descriptors are meaningless.
#[cfg(unix)]
pub(crate) fn dup_fd(fd: i32) -> Option<File> {
    use std::os::unix::io::FromRawFd;

    if fd < 0 {
        return None;
    }
    // SAFETY: `libc::dup` validates `fd` in the kernel (returning `-1` / `EBADF` if closed or
    // invalid) and returns a fresh, exclusively owned descriptor on success.
    let dupfd = unsafe { libc::dup(fd) };
    if dupfd < 0 {
        return None;
    }
    // SAFETY: `dupfd >= 0` is a freshly allocated open descriptor owned solely by this call.
    Some(unsafe { File::from_raw_fd(dupfd) })
}

/// Host fallback: Android file descriptors are meaningless off-device.
#[cfg(not(unix))]
pub(crate) fn dup_fd(_fd: i32) -> Option<File> {
    None
}

#[cfg(unix)]
pub(crate) struct Map {
    /// Page-aligned mapping base, as returned by `mmap`.
    addr: NonNull<u8>,
    /// Length of the mapping, including the alignment slack before `offset`.
    len: usize,
    /// Where the requested region starts within the mapping.
    slack: usize,
}

/// Host fallback: plain heap buffer. A multi-hundred-MB host test store is not
/// the deployment target (the service is Android-only), so resident memory is
/// acceptable here; on-device this code never runs.
#[cfg(not(unix))]
pub(crate) struct Map {
    buf: Vec<u8>,
}

// SAFETY: The mapping is `PROT_READ | MAP_PRIVATE` and never mutated after construction, so
// sharing or moving `Map` across threads cannot cause data races.
#[cfg(unix)]
unsafe impl Send for Map {}
// SAFETY: Read-only shared access to an immutable `PROT_READ` mapping is thread-safe.
#[cfg(unix)]
unsafe impl Sync for Map {}

#[cfg(unix)]
impl Map {
    pub(crate) fn new(file: &File, offset: u64, len: usize) -> Option<Map> {
        use std::os::unix::io::AsRawFd;

        if len == 0 {
            return None;
        }
        // Reject mappings that would extend past EOF so reads from `as_slice` cannot SIGBUS on
        // a truncated file.
        let file_len = file.metadata().ok()?.len();
        let end = offset.checked_add(u64::try_from(len).ok()?)?;
        if end > file_len {
            return None;
        }

        // SAFETY: `sysconf(_SC_PAGESIZE)` has no preconditions and returns the system page size
        // or `-1` on error.
        let page = unsafe { libc::sysconf(libc::_SC_PAGESIZE) };
        if page <= 0 {
            return None;
        }
        let page = u64::try_from(page).ok()?;
        let aligned = offset - (offset % page);
        let slack = usize::try_from(offset - aligned).ok()?;
        let maplen = slack.checked_add(len)?;
        // `std::slice::from_raw_parts` requires the slice byte length to fit in `isize`.
        let _ = isize::try_from(maplen).ok()?;
        let map_off = libc::off_t::try_from(aligned).ok()?;

        // SAFETY: `file` is an open descriptor, `maplen > 0`, `map_off` is page-aligned, and
        // `PROT_READ | MAP_PRIVATE` creates a read-only private mapping whose result is checked
        // against `MAP_FAILED` and null below.
        let addr = unsafe {
            libc::mmap(
                std::ptr::null_mut(),
                maplen,
                libc::PROT_READ,
                libc::MAP_PRIVATE,
                file.as_raw_fd(),
                map_off,
            )
        };
        if addr == libc::MAP_FAILED {
            return None;
        }
        let non_null = NonNull::new(addr.cast::<u8>())?;
        // Probes are scattered single-bit tests, so readahead is wasted IO.
        // SAFETY: `[addr, addr + maplen)` is the live mapping returned by `mmap` above.
        unsafe {
            let _ = libc::madvise(addr, maplen, libc::MADV_RANDOM);
        }
        Some(Map { addr: non_null, len: maplen, slack })
    }

    #[inline]
    pub(crate) fn as_slice(&self) -> &[u8] {
        // SAFETY: `self.addr` points to a valid read-only mapping of `self.len` bytes
        // (`<= isize::MAX`), `self.slack < self.len`, and the mapping stays alive and immutable
        // for the full lifetime of `&self`.
        unsafe {
            std::slice::from_raw_parts(self.addr.as_ptr().add(self.slack), self.len - self.slack)
        }
    }
}

#[cfg(not(unix))]
impl Map {
    pub(crate) fn new(file: &File, offset: u64, len: usize) -> Option<Map> {
        if len == 0 {
            return None;
        }
        let mut f = file.try_clone().ok()?;
        use std::io::{Read, Seek, SeekFrom};
        let _ = f.seek(SeekFrom::Start(offset)).ok()?;
        let mut buf = vec![0u8; len];
        f.read_exact(&mut buf).ok()?;
        Some(Map { buf })
    }

    #[inline]
    pub(crate) fn as_slice(&self) -> &[u8] {
        &self.buf
    }
}

#[cfg(unix)]
impl Drop for Map {
    fn drop(&mut self) {
        // SAFETY: `self.addr` and `self.len` are the exact page-aligned base and length
        // returned by `libc::mmap`, unmapped once on drop.
        unsafe {
            let _ = libc::munmap(self.addr.as_ptr().cast(), self.len);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::{Read, Write};

    fn temp_file(bytes: &[u8]) -> (std::path::PathBuf, File) {
        let path =
            std::env::temp_dir().join(format!("mmap-test-{}-{}", std::process::id(), bytes.len()));
        let mut f = File::create(&path).unwrap();
        f.write_all(bytes).unwrap();
        f.sync_all().unwrap();
        let reopened = File::open(&path).unwrap();
        (path, reopened)
    }

    #[test]
    fn maps_whole_file_and_offset_region() {
        let data: Vec<u8> = (0u8..=255).collect();
        let (path, file) = temp_file(&data);
        let whole = Map::new(&file, 0, data.len()).expect("whole map");
        assert_eq!(whole.as_slice(), &data[..]);
        let tail = Map::new(&file, 100, 56).expect("offset map");
        assert_eq!(tail.as_slice(), &data[100..156]);
        // Unaligned offset exercises the page-slack path on unix.
        let odd = Map::new(&file, 7, 13).expect("unaligned map");
        assert_eq!(odd.as_slice(), &data[7..20]);
        drop((whole, tail, odd));
        let _ = std::fs::remove_file(path);
    }

    #[test]
    fn zero_length_and_beyond_eof_are_rejected() {
        let (path, file) = temp_file(&[1, 2, 3, 4]);
        assert!(Map::new(&file, 0, 0).is_none());
        assert!(Map::new(&file, 0, 5).is_none());
        assert!(Map::new(&file, 2, 3).is_none());
        assert!(Map::new(&file, 5, 1).is_none());
        let _ = std::fs::remove_file(path);
    }

    #[cfg(unix)]
    #[test]
    fn dup_fd_duplicates_valid_fd_and_rejects_invalid() {
        use std::os::unix::io::AsRawFd;

        assert!(dup_fd(-1).is_none());
        let (path, file) = temp_file(&[10, 20, 30, 40, 50]);
        let mut duped = dup_fd(file.as_raw_fd()).expect("valid fd duplicates");
        drop(file);
        let mut got = Vec::new();
        let _ = duped.read_to_end(&mut got).expect("read duped fd");
        assert_eq!(got, vec![10, 20, 30, 40, 50]);
        drop(duped);
        let _ = std::fs::remove_file(path);
    }
}
