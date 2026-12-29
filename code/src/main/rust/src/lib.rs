//! Pure-Rust native syntax highlighter for the `code` app, exposed to Kotlin via one JNI entry
//! point (`Java_com_vayunmathur_code_util_TreeSitterNative_highlight`).
//!
//! Scans a source buffer in a single safe pass for any of the 10 supported languages (`kotlin`,
//! `java`, `javascript`, `typescript`, `python`, `rust`, `go`, `json`, `c`, `cpp`) and returns
//! packed `(startByte, endByte, captureKindOrdinal)` triples that
//! `com.vayunmathur.code.util.TreeSitterNative` maps onto editor colours.
//!
//! The capture-kind ordinals are aligned with the Kotlin `TsKind` enum:
//! `0 keyword, 1 string, 2 number, 3 comment, 4 annotation, 5 function, 6 type, 7 property`.

#[forbid(unsafe_code)]
mod cursor;
#[forbid(unsafe_code)]
mod lang_jvm_web;
#[forbid(unsafe_code)]
mod lang_systems;
#[forbid(unsafe_code)]
mod languages;
#[forbid(unsafe_code)]
mod lexer;
#[forbid(unsafe_code)]
mod scan;

use jni::objects::{JClass, JString};
use jni::sys::jintArray;
use jni::EnvUnowned;

/// `TsKind.KEYWORD` ordinal.
pub(crate) const KIND_KEYWORD: i32 = 0;
/// `TsKind.STRING` ordinal.
pub(crate) const KIND_STRING: i32 = 1;
/// `TsKind.NUMBER` ordinal.
pub(crate) const KIND_NUMBER: i32 = 2;
/// `TsKind.COMMENT` ordinal.
pub(crate) const KIND_COMMENT: i32 = 3;
/// `TsKind.ANNOTATION` ordinal.
pub(crate) const KIND_ANNOTATION: i32 = 4;
/// `TsKind.FUNCTION` ordinal.
pub(crate) const KIND_FUNCTION: i32 = 5;
/// `TsKind.TYPE` ordinal.
pub(crate) const KIND_TYPE: i32 = 6;
/// `TsKind.PROPERTY` ordinal.
pub(crate) const KIND_PROPERTY: i32 = 7;

/// Resolves a language id (see `TreeSitterNative.languageIdFor`) to its language specification.
pub(crate) fn grammar(id: &str) -> Option<&'static languages::LanguageSpec> {
    languages::lookup(id)
}

/// Maps a dotted capture name (e.g. `keyword.control`, `variable.member`) to a `TsKind` ordinal,
/// or `-1` for unmapped capture names.
pub fn kind_for(name: &str) -> i32 {
    match name.split('.').next().unwrap_or("") {
        "keyword" => KIND_KEYWORD,
        "string" | "char" => KIND_STRING,
        "number" | "constant" | "float" => KIND_NUMBER,
        "comment" => KIND_COMMENT,
        "attribute" | "annotation" => KIND_ANNOTATION,
        "function" | "method" => KIND_FUNCTION,
        "type" | "constructor" | "namespace" => KIND_TYPE,
        "property" | "variable" | "field" => KIND_PROPERTY,
        _ => -1,
    }
}

/// Pure highlighting core: lex + classify + collect packed `(startByte, endByte, kind)` triples.
///
/// Returns `None` for an unknown language id; a known language (including an empty buffer) always
/// yields `Some`, possibly empty. Every emitted triple satisfies `0 <= start < end <= source.len()`
/// on valid UTF-8 character boundaries with `kind` in `0..=7`.
pub(crate) fn highlight_source(language_id: &str, source: &str) -> Option<Vec<i32>> {
    let spec = grammar(language_id)?;
    Some(lexer::highlight(spec, source))
}

#[cfg(test)]
#[forbid(unsafe_code)]
mod edge_tests;
#[cfg(test)]
#[forbid(unsafe_code)]
mod highlight_tests;

/// JNI: `TreeSitterNative.highlight(languageId, source): int[]` — packed span triples, or null.
///
/// The body contains zero `unsafe` blocks; `#[allow(unsafe_code)]` covers only the mandatory
/// `#[no_mangle]` JNI symbol export required by the JVM.
#[allow(unsafe_code)]
#[no_mangle]
pub extern "system" fn Java_com_vayunmathur_code_util_TreeSitterNative_highlight<'local>(
    mut env: EnvUnowned<'local>,
    _class: JClass<'local>,
    language_id: JString<'local>,
    source: JString<'local>,
) -> jintArray {
    env.with_env(|env| -> jni::errors::Result<jintArray> {
        let null = std::ptr::null_mut();
        let Ok(id) = language_id.try_to_string(env) else { return Ok(null) };
        let Ok(src) = source.try_to_string(env) else { return Ok(null) };
        let Some(out) = highlight_source(&id, &src) else { return Ok(null) };
        let Ok(arr) = env.new_int_array(out.len()) else { return Ok(null) };
        if arr.set_region(env, 0, &out).is_err() {
            return Ok(null);
        }
        Ok(arr.into_raw())
    })
    .resolve::<jni::errors::LogErrorAndDefault>()
}
