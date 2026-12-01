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
//! * the generated function carries the caller's identifier verbatim under
//!   `#[no_mangle]`, so the exported symbol name is unchanged;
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
