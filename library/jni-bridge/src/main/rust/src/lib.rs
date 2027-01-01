//! Shared scaffold for Rust JNI surfaces.
//!
//! Every cdylib in this repo repeats the same native-method scaffold:
//! `#[no_mangle] pub extern "system" fn Java_…(mut env: EnvUnowned, _class:
//! JClass, …)` wrapping a body in `env.with_env(…)` and resolving it with
//! `LogErrorAndDefault`. [`jni_fn!`] generates exactly that scaffold, so a
//! JNI file states only what differs per method: the exported name, the
//! argument list, the return type, and the body.
//!
//! The JNI surface is frozen, and the macro preserves it by construction:
//!
//! * the generated function carries `#[optimize(size)]` and `#[no_mangle]`,
//!   so the exported symbol name is unchanged and `-O3` cdylibs keep cold JNI
//!   marshaling and error-resolution shims compact without affecting the
//!   optimization level of inner compute kernels (`jni_direct!` omits
//!   `#[optimize(size)]` so hot per-frame direct entry points stay `-O3`);
//! * the body runs inside the same `with_env` closure and is resolved with
//!   the same `LogErrorAndDefault` policy, so a `jni::errors::Err` or a panic
//!   is logged and mapped to the return type's default (`null`, `0`, `false`)
//!   exactly as in the hand-written form — no exception reaches Java that did
//!   not reach it before;
//! * arguments (handles, strings, byte arrays, …) are passed through with
//!   the caller's declared types and names, so handle/pointer conventions
//!   and every null check stay in the body, unchanged.
//!
//! The receiver (`_class: JClass<'l>` for the static methods of a Kotlin
//! `object`, or `_this: JObject<'l>` for instance methods) is simply the
//! first declared argument, so both shapes use the same macro.
//!
//! The caller names the `&mut Env` binding lent by `with_env` (written
//! `|env|` above, as in the hand-written closure — a macro-defined name
//! could not bind caller-written uses, by `macro_rules` hygiene), and the
//! body must evaluate to `jni::errors::Result<Ret>` (or `Result<()>` for
//! the void form), exactly like the closure it replaces.
//!
//! Methods whose hand-written form is `pub unsafe extern` keep that
//! qualifier by writing `unsafe` before the name. Methods that ignore
//! their environment entirely (handle getters, fd-based constructors)
//! use the companion [`jni_direct!`], which generates the direct form
//! without adding the `with_env`/`LogErrorAndDefault` layer those methods
//! never had; pure handle destructors use [`jni_destroy!`], which also
//! generates their repeated guard-and-drop body.
//!
//! For JNI direct `java.nio.ByteBuffer` access, [`with_direct_buffer_bytes`]
//! and [`copy_direct_buffer`] centralise the raw pointer/capacity validation
//! and slice creation so downstream crates can forbid `unsafe_code`.

pub use jni;

/// Generates one JNI native method with the repo-standard scaffold.
///
/// Valued form:
///
/// ```ignore
/// jni_fn! { Java_com_example_Native_answer -> jint; (_class: JClass<'l>, x: jint) |env| {
///     let _ = env;
///     Ok(x + 1)
/// } }
/// ```
///
/// Void form (no `-> Ret`): the body evaluates to `Result<()>` and the
/// generated method returns nothing.
///
/// Attributes written before the name (e.g. `#[allow(clippy::…)]`) are
/// forwarded onto the generated function.
///
/// The lifetime `'l` is the JNI frame lifetime introduced by the generated
/// function; argument types such as `JString<'l>` refer to it, as in the
/// hand-written form.
#[macro_export]
macro_rules! jni_fn {
    ($(#[$attr:meta])* $name:ident -> $ret:ty; ($($arg:ident: $arg_ty:ty),* $(,)?) |$env:ident| $body:block) => {
        $(#[$attr])*
        #[optimize(size)]
        #[no_mangle]
        pub extern "system" fn $name<'l>(
            mut env: $crate::jni::EnvUnowned<'l>,
            $($arg: $arg_ty),*
        ) -> $ret {
            env.with_env(|$env| -> $crate::jni::errors::Result<$ret> { $body })
                .resolve::<$crate::jni::errors::LogErrorAndDefault>()
        }
    };
    ($(#[$attr:meta])* $name:ident; ($($arg:ident: $arg_ty:ty),* $(,)?) |$env:ident| $body:block) => {
        $(#[$attr])*
        #[optimize(size)]
        #[no_mangle]
        pub extern "system" fn $name<'l>(
            mut env: $crate::jni::EnvUnowned<'l>,
            $($arg: $arg_ty),*
        ) {
            env.with_env(|$env| -> $crate::jni::errors::Result<()> { $body })
                .resolve::<$crate::jni::errors::LogErrorAndDefault>()
        }
    };
    // Same scaffold for a method whose hand-written form is `pub unsafe extern`:
    // the qualifier is preserved verbatim, so the generated function item has
    // exactly the type the hand-written one had. The body runs in the same
    // `with_env` closure either way, so exception behaviour is unchanged.
    ($(#[$attr:meta])* unsafe $name:ident -> $ret:ty; ($($arg:ident: $arg_ty:ty),* $(,)?) |$env:ident| $body:block) => {
        $(#[$attr])*
        #[optimize(size)]
        #[no_mangle]
        pub unsafe extern "system" fn $name<'l>(
            mut env: $crate::jni::EnvUnowned<'l>,
            $($arg: $arg_ty),*
        ) -> $ret {
            env.with_env(|$env| -> $crate::jni::errors::Result<$ret> { $body })
                .resolve::<$crate::jni::errors::LogErrorAndDefault>()
        }
    };
    ($(#[$attr:meta])* unsafe $name:ident; ($($arg:ident: $arg_ty:ty),* $(,)?) |$env:ident| $body:block) => {
        $(#[$attr])*
        #[optimize(size)]
        #[no_mangle]
        pub unsafe extern "system" fn $name<'l>(
            mut env: $crate::jni::EnvUnowned<'l>,
            $($arg: $arg_ty),*
        ) {
            env.with_env(|$env| -> $crate::jni::errors::Result<()> { $body })
                .resolve::<$crate::jni::errors::LogErrorAndDefault>()
        }
    };
}

/// Generates one JNI native method that never touches its environment.
///
/// A second family of hand-written surfaces takes `_env: EnvUnowned` only to
/// ignore it: handle destructors, capacity/position getters, and fd-based
/// constructors that log and return `0`/`-1` on failure. Routing those
/// through [`jni_fn!`] would *add* behaviour — adapting the env and resolving
/// with `LogErrorAndDefault` clears/logs around a body that today runs bare —
/// so this macro generates the direct form instead: the same
/// `#[no_mangle] pub (unsafe) extern "system"` function, the same ignored
/// `_env` parameter, and the caller's body verbatim. No exception can be
/// thrown, cleared, or logged by the expansion that the hand-written form
/// did not throw, clear, or log, and the exported symbol is unchanged.
///
/// Write `unsafe` before the name when the hand-written form is
/// `pub unsafe extern`, as with [`jni_fn!`].
#[macro_export]
macro_rules! jni_direct {
    ($(#[$attr:meta])* $name:ident -> $ret:ty; ($($arg:ident: $arg_ty:ty),* $(,)?) $body:block) => {
        $(#[$attr])*
        #[no_mangle]
        pub extern "system" fn $name<'l>(
            _env: $crate::jni::EnvUnowned<'l>,
            $($arg: $arg_ty),*
        ) -> $ret $body
    };
    ($(#[$attr:meta])* $name:ident; ($($arg:ident: $arg_ty:ty),* $(,)?) $body:block) => {
        $(#[$attr])*
        #[no_mangle]
        pub extern "system" fn $name<'l>(
            _env: $crate::jni::EnvUnowned<'l>,
            $($arg: $arg_ty),*
        ) $body
    };
    ($(#[$attr:meta])* unsafe $name:ident -> $ret:ty; ($($arg:ident: $arg_ty:ty),* $(,)?) $body:block) => {
        $(#[$attr])*
        #[no_mangle]
        pub unsafe extern "system" fn $name<'l>(
            _env: $crate::jni::EnvUnowned<'l>,
            $($arg: $arg_ty),*
        ) -> $ret $body
    };
    ($(#[$attr:meta])* unsafe $name:ident; ($($arg:ident: $arg_ty:ty),* $(,)?) $body:block) => {
        $(#[$attr])*
        #[no_mangle]
        pub unsafe extern "system" fn $name<'l>(
            _env: $crate::jni::EnvUnowned<'l>,
            $($arg: $arg_ty),*
        ) $body
    };
}

/// Generates one handle destructor: the guard-and-drop shape every
/// `destroy*` native method repeats.
///
/// The expansion is exactly the hand-written form — ignore the env, return
/// on a `0` handle, otherwise reconstruct and drop the boxed handle — so,
/// as with [`jni_direct!`], no exception behaviour changes: the method
/// never touched its environment and still does not. The caller's
/// per-handle `// SAFETY:` comment stays at the call site, above the
/// invocation, where it names the create function the handle came from.
///
/// Syntax: `jni_destroy! { unsafe Java_…_destroyX; (_class: JClass<'l>, handle: jlong): XHandle }`.
#[macro_export]
macro_rules! jni_destroy {
    ($(#[$attr:meta])* unsafe $name:ident; ($class:ident: $class_ty:ty, $handle:ident: $handle_ty:ty): $ty:ty) => {
        $(#[$attr])*
        #[optimize(size)]
        #[no_mangle]
        pub unsafe extern "system" fn $name<'l>(
            _env: $crate::jni::EnvUnowned<'l>,
            $class: $class_ty,
            $handle: $handle_ty,
        ) {
            if $handle == 0 {
                return;
            }
            drop(unsafe { Box::from_raw($handle as *mut $ty) });
        }
    };
}

/// Validates a raw `(address, capacity)` pair before forming a `&[u8]`.
///
/// Returns `None` if:
/// - `capacity > isize::MAX as usize` (required by [`std::slice::from_raw_parts`],
///   and also rejects any negative `jlong` other than `-1` cast to `usize` by `jni`),
/// - `capacity > 0` and `address` is null, or
/// - `address.addr() + capacity` would overflow `usize`.
///
/// For `capacity == 0`, returns a non-null dangling pointer and `0` length so
/// [`std::slice::from_raw_parts`] is never given a null pointer.
fn validate_raw_buffer(address: *const u8, capacity: usize) -> Option<(*const u8, usize)> {
    if capacity > isize::MAX as usize {
        return None;
    }
    if capacity == 0 {
        return Some((std::ptr::NonNull::dangling().as_ptr(), 0));
    }
    if address.is_null() {
        return None;
    }
    let _end = address.addr().checked_add(capacity)?;
    Some((address, capacity))
}

/// Borrows the backing bytes of a direct `java.nio.ByteBuffer` for the duration
/// of `f`, with zero copies.
///
/// Returns `None` if `buffer` is null, is not a direct `ByteBuffer`, or reports
/// an invalid address or capacity (including negative/overflowing capacities).
/// For a zero-capacity direct `ByteBuffer`, `f` is invoked with `&[]`.
///
/// Because `f` receives only `&[u8]` (never `env`) with a scoped lifetime, the
/// slice cannot escape this call and `f` cannot re-enter Java on this thread to
/// mutate `buffer` while the borrow is active. Only a shared `&[u8]` is formed,
/// so duplicate or sliced `ByteBuffer` views never create aliasing `&mut`
/// references. Callers must still ensure no other thread mutates the buffer's
/// backing memory concurrently during the synchronous JNI call.
pub fn with_direct_buffer_bytes<R>(
    env: &jni::Env<'_>,
    buffer: &jni::objects::JByteBuffer<'_>,
    f: impl FnOnce(&[u8]) -> R,
) -> Option<R> {
    let capacity = env.get_direct_buffer_capacity(buffer).ok()?;
    if capacity == 0 {
        return Some(f(&[]));
    }
    let address = env.get_direct_buffer_address(buffer).ok()?;
    let (ptr, len) = validate_raw_buffer(address.cast_const(), capacity)?;
    // SAFETY:
    // - `buffer` is a live JNI local reference borrowed for the entire call, so
    //   the JVM keeps the backing direct-buffer allocation alive while `f` runs.
    // - `validate_raw_buffer` verified `ptr` is non-null, `len <= isize::MAX as usize`,
    //   and `ptr.addr() + len` does not wrap `usize`.
    // - `u8` has alignment 1, so any non-null pointer is properly aligned.
    // - Only a shared `&[u8]` is created and its lifetime is strictly scoped to `f`,
    //   which does not receive `env` and cannot re-enter Java to mutate `buffer`
    //   while the slice is live; callers guarantee no concurrent cross-thread writes
    //   to the buffer during this synchronous JNI call.
    #[allow(unsafe_code)]
    let bytes = unsafe { std::slice::from_raw_parts(ptr, len) };
    Some(f(bytes))
}

/// Copies the backing bytes of a direct `java.nio.ByteBuffer` into an owned
/// `Vec<u8>`.
///
/// Returns `None` if `buffer` is null, is not a direct `ByteBuffer`, or reports
/// an invalid address or capacity. Prefer [`with_direct_buffer_bytes`] on hot
/// paths (such as per-frame camera planes) to avoid copying; use this helper
/// when the bytes must outlive the borrow or be used alongside subsequent `env`
/// calls.
pub fn copy_direct_buffer(
    env: &jni::Env<'_>,
    buffer: &jni::objects::JByteBuffer<'_>,
) -> Option<Vec<u8>> {
    with_direct_buffer_bytes(env, buffer, <[u8]>::to_vec)
}

#[cfg(test)]
mod direct_buffer_tests {
    use super::validate_raw_buffer;

    #[test]
    fn rejects_null_pointer_with_nonzero_capacity() {
        assert_eq!(validate_raw_buffer(std::ptr::null(), 1), None);
        assert_eq!(validate_raw_buffer(std::ptr::null(), 4096), None);
    }

    #[test]
    fn accepts_zero_capacity_even_with_null_pointer() {
        assert!(matches!(
            validate_raw_buffer(std::ptr::null(), 0),
            Some((ptr, 0)) if !ptr.is_null()
        ));
    }

    #[test]
    fn accepts_zero_capacity_with_valid_pointer() {
        let data = [1u8, 2, 3];
        assert!(matches!(
            validate_raw_buffer(data.as_ptr(), 0),
            Some((ptr, 0)) if !ptr.is_null()
        ));
    }

    #[test]
    fn accepts_valid_pointer_and_capacity() {
        let data = [10u8, 20, 30, 40];
        assert_eq!(
            validate_raw_buffer(data.as_ptr(), data.len()),
            Some((data.as_ptr(), data.len()))
        );
    }

    #[test]
    fn rejects_negative_or_oversized_capacity() {
        let data = [0u8; 8];
        // Simulates a negative jlong (-1 or -2) cast to usize.
        assert_eq!(validate_raw_buffer(data.as_ptr(), (-1_isize) as usize), None);
        assert_eq!(validate_raw_buffer(data.as_ptr(), (-2_isize) as usize), None);
        assert_eq!(validate_raw_buffer(data.as_ptr(), (isize::MAX as usize) + 1), None);
    }

    #[test]
    fn rejects_address_space_overflow() {
        let high_ptr = std::ptr::without_provenance::<u8>(usize::MAX - 4);
        assert_eq!(validate_raw_buffer(high_ptr, 5), None);
        // One-past-the-end at usize::MAX does not wrap.
        assert_eq!(validate_raw_buffer(high_ptr, 4), Some((high_ptr, 4)));
    }
}
