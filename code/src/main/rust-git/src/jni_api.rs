//! JNI bindings for `com.vayunmathur.code.platform.GitNative`.
//!
//! Every fallible entry point returns a JSON envelope string:
//! - success: `{"ok": <payload>}`
//! - failure: `{"err": "<message>", "kind": "io" | "state"}`

use std::path::Path;

use jni::objects::{JClass, JString};
use jni::sys::{jboolean, jint, jstring};
use jni::Env;
use jni_bridge::jni_fn;
use serde::Serialize;

use crate::error::{GitError, GitResult};
use crate::http_transport::JniHttpTransport;
use crate::ops;
use crate::remote_http::{clone_repo, pull_repo, push_repo};

#[derive(Serialize)]
struct OkEnvelope<T: Serialize> {
    ok: T,
}

#[derive(Serialize)]
struct ErrEnvelope<'a> {
    err: &'a str,
    kind: &'a str,
}

fn encode_result<T: Serialize>(res: GitResult<T>) -> String {
    match res {
        Ok(val) => serde_json::to_string(&OkEnvelope { ok: val })
            .unwrap_or_else(|_| r#"{"err":"serialization failed","kind":"state"}"#.to_string()),
        Err(err) => {
            serde_json::to_string(&ErrEnvelope { err: err.message(), kind: err.kind_tag() })
                .unwrap_or_else(|_| {
                    r#"{"err":"error serialization failed","kind":"state"}"#.to_string()
                })
        }
    }
}

fn to_jstring(env: &mut Env, s: &str) -> jstring {
    match env.new_string(s) {
        Ok(js) => js.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

fn read_str(env: &Env, s: &JString) -> GitResult<String> {
    s.try_to_string(env).map_err(|e| GitError::state(format!("invalid JNI string: {e}")))
}

jni_fn! {
    /// Initializes the `jni_http` bridge against `com.vayunmathur.library.network.NativeHttpBridge`.
    Java_com_vayunmathur_code_platform_GitNative_nativeInitHttpBridge -> jboolean;
    (_class: JClass<'l>) |env| {
        Ok(jni_http::init(env))
    }
}

jni_fn! {
    /// Returns true if `dir` contains a `.git` entry.
    Java_com_vayunmathur_code_platform_GitNative_nativeIsRepo -> jboolean;
    (_class: JClass<'l>, dir: JString<'l>) |env| {
        let Ok(path) = read_str(env, &dir) else { return Ok(false) };
        Ok(ops::is_repo(Path::new(&path)))
    }
}

jni_fn! {
    /// Initializes a standard or bare Git repository at `dir`.
    Java_com_vayunmathur_code_platform_GitNative_nativeInit -> jstring;
    (_class: JClass<'l>, dir: JString<'l>, bare: jboolean) |env| {
        let res = read_str(env, &dir).and_then(|p| ops::init(Path::new(&p), bare).map(|()| true));
        Ok(to_jstring(env, &encode_result(res)))
    }
}

jni_fn! {
    /// Returns the current branch name of `dir`.
    Java_com_vayunmathur_code_platform_GitNative_nativeCurrentBranch -> jstring;
    (_class: JClass<'l>, dir: JString<'l>) |env| {
        let res = read_str(env, &dir).and_then(|p| ops::current_branch(Path::new(&p)));
        Ok(to_jstring(env, &encode_result(res)))
    }
}

jni_fn! {
    /// Computes repository status (`branch`, `staged`, `unstaged`, `untracked`).
    Java_com_vayunmathur_code_platform_GitNative_nativeStatus -> jstring;
    (_class: JClass<'l>, dir: JString<'l>) |env| {
        let res = read_str(env, &dir).and_then(|p| ops::status(Path::new(&p)));
        Ok(to_jstring(env, &encode_result(res)))
    }
}

jni_fn! {
    /// Stages a path (or its deletion) in `dir`.
    Java_com_vayunmathur_code_platform_GitNative_nativeStage -> jstring;
    (_class: JClass<'l>, dir: JString<'l>, path: JString<'l>) |env| {
        let res = (|| {
            let d = read_str(env, &dir)?;
            let p = read_str(env, &path)?;
            ops::stage(Path::new(&d), &p)?;
            Ok(true)
        })();
        Ok(to_jstring(env, &encode_result(res)))
    }
}

jni_fn! {
    /// Unstages a path in `dir` back to `HEAD`.
    Java_com_vayunmathur_code_platform_GitNative_nativeUnstage -> jstring;
    (_class: JClass<'l>, dir: JString<'l>, path: JString<'l>) |env| {
        let res = (|| {
            let d = read_str(env, &dir)?;
            let p = read_str(env, &path)?;
            ops::unstage(Path::new(&d), &p)?;
            Ok(true)
        })();
        Ok(to_jstring(env, &encode_result(res)))
    }
}

jni_fn! {
    /// Creates a commit from the index and returns the 7-char short SHA.
    Java_com_vayunmathur_code_platform_GitNative_nativeCommit -> jstring;
    (
        _class: JClass<'l>,
        dir: JString<'l>,
        message: JString<'l>,
        name: JString<'l>,
        email: JString<'l>,
    ) |env| {
        let res = (|| {
            let d = read_str(env, &dir)?;
            let m = read_str(env, &message)?;
            let n = read_str(env, &name)?;
            let e = read_str(env, &email)?;
            ops::commit(Path::new(&d), &m, &n, &e)
        })();
        Ok(to_jstring(env, &encode_result(res)))
    }
}

jni_fn! {
    /// Walks commit history up to `max` entries.
    Java_com_vayunmathur_code_platform_GitNative_nativeLog -> jstring;
    (_class: JClass<'l>, dir: JString<'l>, max: jint) |env| {
        let res = read_str(env, &dir)
            .and_then(|d| ops::log(Path::new(&d), usize::try_from(max.max(0)).unwrap_or(0)));
        Ok(to_jstring(env, &encode_result(res)))
    }
}

jni_fn! {
    /// Returns the unified diff for `path`.
    Java_com_vayunmathur_code_platform_GitNative_nativeDiff -> jstring;
    (_class: JClass<'l>, dir: JString<'l>, path: JString<'l>, staged: jboolean) |env| {
        let res = (|| {
            let d = read_str(env, &dir)?;
            let p = read_str(env, &path)?;
            ops::diff(Path::new(&d), &p, staged)
        })();
        Ok(to_jstring(env, &encode_result(res)))
    }
}

jni_fn! {
    /// Lists local branch names sorted ascending.
    Java_com_vayunmathur_code_platform_GitNative_nativeBranches -> jstring;
    (_class: JClass<'l>, dir: JString<'l>) |env| {
        let res = read_str(env, &dir).and_then(|d| ops::branches(Path::new(&d)));
        Ok(to_jstring(env, &encode_result(res)))
    }
}

jni_fn! {
    /// Creates a new branch at `HEAD`.
    Java_com_vayunmathur_code_platform_GitNative_nativeCreateBranch -> jstring;
    (_class: JClass<'l>, dir: JString<'l>, name: JString<'l>) |env| {
        let res = (|| {
            let d = read_str(env, &dir)?;
            let n = read_str(env, &name)?;
            ops::create_branch(Path::new(&d), &n)?;
            Ok(true)
        })();
        Ok(to_jstring(env, &encode_result(res)))
    }
}

jni_fn! {
    /// Checks out an existing local branch.
    Java_com_vayunmathur_code_platform_GitNative_nativeCheckout -> jstring;
    (_class: JClass<'l>, dir: JString<'l>, name: JString<'l>) |env| {
        let res = (|| {
            let d = read_str(env, &dir)?;
            let n = read_str(env, &name)?;
            ops::checkout(Path::new(&d), &n)?;
            Ok(true)
        })();
        Ok(to_jstring(env, &encode_result(res)))
    }
}

jni_fn! {
    /// Clones a remote repository (`https://`, `http://`, `file://`, or local path) into `dir`.
    Java_com_vayunmathur_code_platform_GitNative_nativeClone -> jstring;
    (
        _class: JClass<'l>,
        url: JString<'l>,
        dir: JString<'l>,
        username: JString<'l>,
        token: JString<'l>,
    ) |env| {
        let _ = jni_http::init(env);
        let res = (|| {
            let u = read_str(env, &url)?;
            let d = read_str(env, &dir)?;
            let user = read_str(env, &username)?;
            let tok = read_str(env, &token)?;
            clone_repo(&JniHttpTransport, &u, Path::new(&d), &user, &tok)?;
            Ok(true)
        })();
        Ok(to_jstring(env, &encode_result(res)))
    }
}

jni_fn! {
    /// Pulls from the configured remote into `dir`.
    Java_com_vayunmathur_code_platform_GitNative_nativePull -> jstring;
    (
        _class: JClass<'l>,
        dir: JString<'l>,
        username: JString<'l>,
        token: JString<'l>,
    ) |env| {
        let _ = jni_http::init(env);
        let res = (|| {
            let d = read_str(env, &dir)?;
            let user = read_str(env, &username)?;
            let tok = read_str(env, &token)?;
            pull_repo(&JniHttpTransport, Path::new(&d), &user, &tok)?;
            Ok(true)
        })();
        Ok(to_jstring(env, &encode_result(res)))
    }
}

jni_fn! {
    /// Pushes the active branch of `dir` to its configured remote.
    Java_com_vayunmathur_code_platform_GitNative_nativePush -> jstring;
    (
        _class: JClass<'l>,
        dir: JString<'l>,
        username: JString<'l>,
        token: JString<'l>,
    ) |env| {
        let _ = jni_http::init(env);
        let res = (|| {
            let d = read_str(env, &dir)?;
            let user = read_str(env, &username)?;
            let tok = read_str(env, &token)?;
            push_repo(&JniHttpTransport, Path::new(&d), &user, &tok)?;
            Ok(true)
        })();
        Ok(to_jstring(env, &encode_result(res)))
    }
}
