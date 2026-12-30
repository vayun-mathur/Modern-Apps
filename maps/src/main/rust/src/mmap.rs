#![allow(unsafe_code)]
//! Read-only file memory mapping (`MmapRegion`).
//!
//! This module is the crate's sole unavoidable OS FFI boundary for mapping
//! routing and transit pack files read-only into memory. Everything else in
//! `src/` stays 100% safe Rust under `#![deny(unsafe_code)]`.

#[cfg(unix)]
use std::ffi::CString;
#[cfg(unix)]
use std::ptr;

/// Owns a read-only `mmap` region and unmaps it on drop.
pub(crate) struct MmapRegion {
    ptr: *mut libc::c_void,
    len: usize,
}

// The mapped file is read-only (`PROT_READ`), immutable for the lifetime of
// `MmapRegion`, and unmapped only in `Drop` when no references remain.
unsafe impl Send for MmapRegion {}
unsafe impl Sync for MmapRegion {}

impl MmapRegion {
    /// mmap `path` read-only. Returns `None` for missing/empty/unreadable files,
    /// mirroring the C++ `m_file` lambda.
    #[cfg(unix)]
    pub(crate) fn map(path: &str) -> Option<MmapRegion> {
        let c = CString::new(path).ok()?;
        unsafe {
            let fd = libc::open(c.as_ptr(), libc::O_RDONLY);
            if fd < 0 {
                return None;
            }
            let end = libc::lseek(fd, 0, libc::SEEK_END);
            let Ok(len) = usize::try_from(end) else {
                let _ = libc::close(fd);
                return None;
            };
            if len == 0 {
                let _ = libc::close(fd);
                return None;
            }
            let ptr = libc::mmap(ptr::null_mut(), len, libc::PROT_READ, libc::MAP_SHARED, fd, 0);
            let _ = libc::close(fd);
            if ptr == libc::MAP_FAILED {
                return None;
            }
            Some(MmapRegion { ptr, len })
        }
    }

    /// This crate ships to Android, so the real loader is Unix-only. The stub
    /// exists purely so a host `cargo test` can build and exercise the parts
    /// that don't need a pack file (the in-memory transit index).
    #[cfg(not(unix))]
    pub(crate) fn map(_path: &str) -> Option<MmapRegion> {
        None
    }

    /// View the entire mapped region as a read-only byte slice.
    #[inline]
    pub(crate) fn as_bytes(&self) -> &[u8] {
        // SAFETY: `self.ptr` was returned by a successful `mmap` of `self.len`
        // readable bytes and stays mapped until `Drop`.
        unsafe { std::slice::from_raw_parts(self.ptr as *const u8, self.len) }
    }

    /// Byte length of the mapped region.
    #[inline]
    pub(crate) fn len(&self) -> usize {
        self.len
    }
}

#[cfg(unix)]
impl Drop for MmapRegion {
    fn drop(&mut self) {
        // SAFETY: `self.ptr` and `self.len` come from `mmap` in `MmapRegion::map`
        // and are unmapped exactly once here.
        unsafe {
            let _ = libc::munmap(self.ptr, self.len);
        }
    }
}
