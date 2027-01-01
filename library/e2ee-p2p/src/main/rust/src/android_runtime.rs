//! Minimal `#![no_std]` Android Bionic runtime for `libe2ee_pqc.so`.
//!
//! Provides:
//! - Direct Bionic `libc.so` linkage (`DT_NEEDED: [libc.so]` only),
//! - `rust_eh_personality` and `#[panic_handler]` calling `abort(3)`,
//! - `#[global_allocator]` wrapping Bionic `malloc`/`posix_memalign`/`free` (eliminated by
//!   LTO in standalone builds, while keeping multi-crate `-Pmodernapps.batchCargo=true` builds
//!   compiling cleanly if workspace feature unification enables `sha2/alloc`),
//! - `OsGetrandomRng` backed directly by Bionic's `getrandom(2)` (guaranteed on Android API 28+
//!   and allowlisted by `ma_seccomp`).

use core::alloc::{GlobalAlloc, Layout};
use core::ffi::{c_int, c_uint, c_void};
use core::num::NonZeroU32;
use core::panic::PanicInfo;
use core::ptr;

const EINTR: c_int = 4;

const GETRANDOM_ERR_CODE: NonZeroU32 = match NonZeroU32::new(fips203::RngError::CUSTOM_START) {
    Some(code) => code,
    None => unreachable!(),
};

#[link(name = "c")]
extern "C" {
    fn abort() -> !;
    fn __errno() -> *mut c_int;
    fn getrandom(buf: *mut c_void, buflen: usize, flags: c_uint) -> isize;
    fn malloc(size: usize) -> *mut c_void;
    fn free(ptr: *mut c_void);
    fn posix_memalign(memptr: *mut *mut c_void, alignment: usize, size: usize) -> c_int;
}

// Prebuilt `libcore` / `libcompiler_builtins` ship with unwind-mode `.eh_frame` CIEs
// referencing `rust_eh_personality`. Defining a non-`pub` stub satisfies the linker
// locally without exporting it in `.dynsym` (`cdylib` hides non-`pub` symbols) and
// without pulling in `libstd` / `libunwind`; it is unreachable under `panic = "abort"`.
#[no_mangle]
extern "C" fn rust_eh_personality() {
    // SAFETY: Unreachable under `panic = "abort"`; abort immediately if ever invoked.
    unsafe { abort() }
}

#[panic_handler]
fn panic_handler(_info: &PanicInfo<'_>) -> ! {
    // SAFETY: `abort(3)` terminates the process immediately (`panic = "abort"`).
    unsafe { abort() }
}

struct LibcAlloc;

// SAFETY: Delegates directly to Bionic's thread-safe `malloc`/`posix_memalign`/`free`.
unsafe impl GlobalAlloc for LibcAlloc {
    unsafe fn alloc(&self, layout: Layout) -> *mut u8 {
        let size = layout.size().max(1);
        let align = layout.align();
        if align <= core::mem::size_of::<usize>() {
            // SAFETY: Bionic `malloc` returns memory aligned to at least `alignof(max_align_t)`.
            unsafe { malloc(size) }.cast::<u8>()
        } else {
            let mut out: *mut c_void = ptr::null_mut();
            let align = align.max(core::mem::size_of::<*mut c_void>());
            // SAFETY: `align` is a power of two >= `sizeof(void*)` and `out` is a valid stack pointer.
            let rc = unsafe { posix_memalign(&mut out, align, size) };
            if rc == 0 {
                out.cast::<u8>()
            } else {
                ptr::null_mut()
            }
        }
    }

    unsafe fn dealloc(&self, ptr: *mut u8, _layout: Layout) {
        // SAFETY: `ptr` was allocated by `malloc` or `posix_memalign` above.
        unsafe { free(ptr.cast::<c_void>()) }
    }
}

#[global_allocator]
static ALLOC: LibcAlloc = LibcAlloc;

fn last_errno() -> c_int {
    // SAFETY: Bionic's `__errno()` returns a valid thread-local pointer to `errno`.
    unsafe {
        let ptr = __errno();
        if ptr.is_null() {
            -1
        } else {
            *ptr
        }
    }
}

/// Fill `dst` with OS CSPRNG bytes via Bionic `getrandom(2)`, retrying on `EINTR` and short reads.
pub(crate) fn getrandom_fill(dst: &mut [u8]) -> Result<(), ()> {
    let mut filled = 0usize;
    while filled < dst.len() {
        let remaining = dst.len() - filled;
        // SAFETY: `dst.as_mut_ptr().add(filled)` points to `remaining` writable bytes in `dst`.
        let n = unsafe { getrandom(dst.as_mut_ptr().add(filled).cast::<c_void>(), remaining, 0) };
        if n > 0 {
            let got = n as usize;
            if got > remaining {
                return Err(());
            }
            filled += got;
        } else if n == 0 || last_errno() != EINTR {
            return Err(());
        }
    }
    Ok(())
}

/// `CryptoRngCore` (via `fips203` re-export of `rand_core 0.6`) backed directly by `getrandom(2)`.
pub(crate) struct OsGetrandomRng;

impl fips203::RngCore for OsGetrandomRng {
    fn next_u32(&mut self) -> u32 {
        let mut buf = [0u8; 4];
        self.fill_bytes(&mut buf);
        u32::from_le_bytes(buf)
    }

    fn next_u64(&mut self) -> u64 {
        let mut buf = [0u8; 8];
        self.fill_bytes(&mut buf);
        u64::from_le_bytes(buf)
    }

    fn fill_bytes(&mut self, dest: &mut [u8]) {
        if self.try_fill_bytes(dest).is_err() {
            // SAFETY: Unrecoverable OS CSPRNG failure; abort rather than using zeroed entropy.
            unsafe { abort() }
        }
    }

    fn try_fill_bytes(&mut self, dest: &mut [u8]) -> Result<(), fips203::RngError> {
        getrandom_fill(dest).map_err(|()| fips203::RngError::from(GETRANDOM_ERR_CODE))
    }
}

impl fips203::CryptoRng for OsGetrandomRng {}
