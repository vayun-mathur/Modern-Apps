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
}
